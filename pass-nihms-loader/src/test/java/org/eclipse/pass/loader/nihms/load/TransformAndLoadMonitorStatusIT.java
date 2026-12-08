/*
 * Copyright 2026 Johns Hopkins University
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.eclipse.pass.loader.nihms.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.eclipse.pass.loader.nihms.client.NihmsPassClientService;
import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.eclipse.pass.support.client.PassClientSelector;
import org.eclipse.pass.support.client.RSQL;
import org.eclipse.pass.support.client.model.CopyStatus;
import org.eclipse.pass.support.client.model.Deposit;
import org.eclipse.pass.support.client.model.DepositStatus;
import org.eclipse.pass.support.client.model.Grant;
import org.eclipse.pass.support.client.model.Publication;
import org.eclipse.pass.support.client.model.Repository;
import org.eclipse.pass.support.client.model.RepositoryCopy;
import org.eclipse.pass.support.client.model.Source;
import org.eclipse.pass.support.client.model.Submission;
import org.eclipse.pass.support.client.model.SubmissionStatus;
import org.eclipse.pass.support.client.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests the NIHMS institutional monitor cases that are not a manuscript simply moving through NIHMS to PMC:
 * manuscripts that are stalled waiting on a person, removed from processing, not submitted yet, or do not have a
 * PMID yet.
 */
public class TransformAndLoadMonitorStatusIT extends NihmsSubmissionEtlITBase {

    private static final String DATE = "2024-05-06 07:08:09";

    private String pmid;
    private String awardNumber;
    private String rawNihmsId;
    private User pi;
    private Grant grant;

    @BeforeEach
    public void setup() throws Exception {
        pmid = UUID.randomUUID().toString();
        awardNumber = UUID.randomUUID().toString();
        rawNihmsId = UUID.randomUUID().toString();
        pi = new User();
        passClient.createObject(pi);
        grant = createGrant(awardNumber, pi);
    }

    /**
     * A new manuscript that NIHMS has been waiting on the reviewer for creates a stalled RepositoryCopy and a
     * Submission that needs attention
     */
    @Test
    public void testNewStalledPublication() throws Exception {
        setMockPMRecord(pmid);

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.AWAITING_USER, pmid, DATE, 45));

        Publication publication = findPublicationByPmid();
        RepositoryCopy repoCopy = findRepositoryCopy(publication);
        assertEquals(CopyStatus.STALLED, repoCopy.getCopyStatus());
        assertEquals(List.of("NIHMS" + rawNihmsId), repoCopy.getExternalIds());
        assertNull(repoCopy.getAccessUrl());

        Submission submission = findSubmission(publication);
        assertTrue(submission.getSubmitted());
        assertEquals(Source.OTHER, submission.getSource());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, submission.getSubmissionStatus());
    }

    /**
     * A manuscript that NIHMS has only just started waiting on a person for is not stalled. It becomes stalled
     * on a later load, and is in progress again once the person has acted.
     */
    @Test
    public void testInProgressThenStalledThenInProgress() throws Exception {
        setMockPMRecord(pmid);

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.AWAITING_USER, pmid, DATE, 2));
        Publication publication = findPublicationByPmid();
        assertEquals(CopyStatus.IN_PROGRESS, findRepositoryCopy(publication).getCopyStatus());
        assertEquals(SubmissionStatus.SUBMITTED, findSubmission(publication).getSubmissionStatus());

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.AWAITING_USER, pmid, DATE, 30));
        assertEquals(CopyStatus.STALLED, findRepositoryCopy(publication).getCopyStatus());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, findSubmission(publication).getSubmissionStatus());

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.IN_PROCESS, pmid, DATE, 0));
        assertEquals(CopyStatus.IN_PROGRESS, findRepositoryCopy(publication).getCopyStatus());
        assertEquals(SubmissionStatus.SUBMITTED, findSubmission(publication).getSubmissionStatus());

        assertEquals(1, countSubmissions(publication));
    }

    /**
     * A manuscript without a PMID that was deposited through PASS is matched by the NIHMS ID of the Deposit.
     * The RepositoryCopy and Deposit are updated, and no Publication or Submission is created.
     */
    @Test
    public void testNoPmidMatchingPassDeposit() throws Exception {
        Publication publication = createPassPublication();
        Submission submission = createPassSubmission(publication);
        RepositoryCopy rc = createRepositoryCopy(publication, CopyStatus.ACCEPTED);
        Deposit deposit = createPassDeposit(submission, rc);

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.IN_PROCESS, null, DATE, 1));

        rc = passClient.getObject(rc);
        assertEquals(CopyStatus.IN_PROGRESS, rc.getCopyStatus());
        assertEquals(List.of("NIHMS" + rawNihmsId), rc.getExternalIds());
        assertEquals(DepositStatus.SUBMITTED, passClient.getObject(deposit).getDepositStatus());

        publication = passClient.getObject(publication);
        assertNull(publication.getPmid());
        assertEquals(1, countSubmissions(publication));
        assertEquals(1, countPublications());
        assertEquals(Source.PASS, passClient.getObject(submission).getSource());
    }

    /**
     * A manuscript without a PMID that was not deposited through PASS is skipped
     */
    @Test
    public void testNoPmidNotInPassSkipped() throws Exception {
        assertThrows(NihmsRowSkippedException.class, () -> nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.IN_PROCESS, null, DATE, 1)));

        assertEquals(0, countPublications());
    }

    /**
     * A manuscript deposited through PASS that was removed from NIHMS processing has its RepositoryCopy and
     * Deposit rejected
     */
    @Test
    public void testRemovedMatchingPassDeposit() throws Exception {
        Publication publication = createPassPublication();
        Submission submission = createPassSubmission(publication);
        RepositoryCopy rc = createRepositoryCopy(publication, CopyStatus.IN_PROGRESS);
        Deposit deposit = createPassDeposit(submission, rc);

        nihmsTransformLoadService.transformAndLoadNihmsPub(newNihmsPub(NihmsStatus.REMOVED, null, null, 12));

        assertEquals(CopyStatus.REJECTED, passClient.getObject(rc).getCopyStatus());
        assertEquals(DepositStatus.REJECTED, passClient.getObject(deposit).getDepositStatus());
        assertEquals(1, countSubmissions(publication));
        assertEquals(1, countPublications());
    }

    /**
     * A removed manuscript that is not in PASS is skipped, even when it has a PMID
     */
    @Test
    public void testRemovedNotInPassSkipped() throws Exception {
        setMockPMRecord(pmid);

        assertThrows(NihmsRowSkippedException.class, () -> nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.REMOVED, pmid, DATE, 12)));

        assertEquals(0, countPublications());
    }

    /**
     * A manuscript that the submitter has not finished submitting to NIHMS is skipped when it is not in PASS
     */
    @Test
    public void testNotSubmittedNotInPassSkipped() throws Exception {
        setMockPMRecord(pmid);

        assertThrows(NihmsRowSkippedException.class, () -> nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.NOT_SUBMITTED, pmid, null, 45)));

        assertEquals(0, countPublications());
    }

    /**
     * A manuscript that the submitter has not finished submitting to NIHMS does not get a RepositoryCopy or a
     * Submission when its Publication is in PASS
     */
    @Test
    public void testNotSubmittedPublicationInPassSkipped() throws Exception {
        Publication publication = createPassPublication();
        publication.setPmid(pmid);
        passClient.updateObject(publication);

        assertThrows(NihmsRowSkippedException.class, () -> nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.NOT_SUBMITTED, pmid, null, 45)));

        assertEquals(0, countSubmissions(publication));
        assertEquals(0, countRepositoryCopies(publication));
    }

    /**
     * A manuscript loaded while NIHMS was processing it, that goes back to waiting for the submitter, still has
     * its RepositoryCopy and Submission updated
     */
    @Test
    public void testNotSubmittedUpdatesEarlierLoad() throws Exception {
        setMockPMRecord(pmid);

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.IN_PROCESS, pmid, DATE, 0));
        Publication publication = findPublicationByPmid();
        assertEquals(CopyStatus.IN_PROGRESS, findRepositoryCopy(publication).getCopyStatus());

        nihmsTransformLoadService.transformAndLoadNihmsPub(
            newNihmsPub(NihmsStatus.NOT_SUBMITTED, pmid, null, 45));
        assertEquals(CopyStatus.STALLED, findRepositoryCopy(publication).getCopyStatus());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, findSubmission(publication).getSubmissionStatus());
        assertEquals(1, countSubmissions(publication));
    }

    /**
     * A manuscript deposited through PASS whose Publication has the PMID is found by PMID, and the Deposit with
     * its NIHMS ID is still updated
     */
    @Test
    public void testPmidInPassUpdatesPassDeposit() throws Exception {
        Publication publication = createPassPublication();
        publication.setPmid(pmid);
        passClient.updateObject(publication);
        Submission submission = createPassSubmission(publication);
        RepositoryCopy rc = createRepositoryCopy(publication, CopyStatus.IN_PROGRESS);
        Deposit deposit = createPassDeposit(submission, rc);

        NihmsPublication complete = new NihmsPublication(NihmsStatus.COMPLETE, pmid, awardNumber, rawNihmsId,
                                                         "7654321", DATE, DATE, DATE, title, 3);
        nihmsTransformLoadService.transformAndLoadNihmsPub(complete);

        assertEquals(CopyStatus.COMPLETE, passClient.getObject(rc).getCopyStatus());
        assertEquals(DepositStatus.ACCEPTED, passClient.getObject(deposit).getDepositStatus());
        assertEquals(1, countPublications());
    }

    /**
     * Loading a record again does not write a Submission that did not change
     */
    @Test
    public void testReloadDoesNotUpdateSubmission() throws Exception {
        setMockPMRecord(pmid);
        NihmsPublication inProcess = newNihmsPub(NihmsStatus.IN_PROCESS, pmid, DATE, 0);

        nihmsTransformLoadService.transformAndLoadNihmsPub(inProcess);
        assertFalse(nihmsPublicationToSubmission.transform(inProcess).doUpdate());

        Publication publication = findPublicationByPmid();
        assertEquals(1, countSubmissions(publication));
        assertEquals(SubmissionStatus.SUBMITTED, findSubmission(publication).getSubmissionStatus());
    }

    private NihmsPublication newNihmsPub(NihmsStatus status, String pmid, String date, int daysInStatus) {
        return new NihmsPublication(status, pmid, awardNumber, rawNihmsId, null, date, date, null, title,
                                    daysInStatus);
    }

    private Publication createPassPublication() throws IOException {
        // No PMID because it comes through PASS
        Publication publication = new Publication();
        publication.setTitle(title);
        publication.setDoi(doi);
        passClient.createObject(publication);
        return publication;
    }

    private Submission createPassSubmission(Publication publication) throws IOException {
        // submitted by someone other than the PI of the grant
        User submitter = new User();
        passClient.createObject(submitter);

        Submission submission = new Submission();
        submission.setGrants(List.of(grant));
        submission.setPublication(publication);
        submission.setSubmitter(submitter);
        submission.setSource(Source.PASS);
        submission.setSubmitted(true);
        submission.setSubmissionStatus(SubmissionStatus.SUBMITTED);
        submission.getRepositories().add(new Repository(nihmsRepoId));
        passClient.createObject(submission);
        return submission;
    }

    private RepositoryCopy createRepositoryCopy(Publication publication, CopyStatus copyStatus) throws IOException {
        RepositoryCopy rc = new RepositoryCopy();
        rc.setPublication(publication);
        rc.setCopyStatus(copyStatus);
        rc.setRepository(new Repository(nihmsRepoId));
        passClient.createObject(rc);
        return rc;
    }

    private Deposit createPassDeposit(Submission submission, RepositoryCopy rc) throws IOException {
        Deposit deposit = new Deposit();
        deposit.setDepositStatusRef(NihmsPassClientService.NIHMS_DEP_STATUS_REF_PREFIX + rawNihmsId);
        deposit.setSubmission(submission);
        deposit.setRepositoryCopy(rc);
        deposit.setRepository(new Repository(nihmsRepoId));
        deposit.setDepositStatus(DepositStatus.SUBMITTED);
        passClient.createObject(deposit);
        return deposit;
    }

    private Publication findPublicationByPmid() throws IOException {
        PassClientSelector<Publication> selector = new PassClientSelector<>(Publication.class);
        selector.setFilter(RSQL.equals("pmid", pmid));
        return passClient.streamObjects(selector).findFirst().orElseThrow();
    }

    private RepositoryCopy findRepositoryCopy(Publication publication) throws IOException {
        PassClientSelector<RepositoryCopy> selector = new PassClientSelector<>(RepositoryCopy.class);
        selector.setFilter(RSQL.equals("publication.id", publication.getId()));
        List<RepositoryCopy> copies = passClient.streamObjects(selector).toList();
        assertEquals(1, copies.size());
        return copies.get(0);
    }

    private Submission findSubmission(Publication publication) throws IOException {
        PassClientSelector<Submission> selector = new PassClientSelector<>(Submission.class);
        selector.setFilter(RSQL.equals("publication.id", publication.getId()));
        return passClient.streamObjects(selector).findFirst().orElseThrow();
    }

    private long countSubmissions(Publication publication) throws IOException {
        PassClientSelector<Submission> selector = new PassClientSelector<>(Submission.class);
        selector.setFilter(RSQL.equals("publication.id", publication.getId()));
        return passClient.streamObjects(selector).count();
    }

    private long countRepositoryCopies(Publication publication) throws IOException {
        PassClientSelector<RepositoryCopy> selector = new PassClientSelector<>(RepositoryCopy.class);
        selector.setFilter(RSQL.equals("publication.id", publication.getId()));
        return passClient.streamObjects(selector).count();
    }

    private long countPublications() throws IOException {
        return passClient.streamObjects(new PassClientSelector<>(Publication.class)).count();
    }

}
