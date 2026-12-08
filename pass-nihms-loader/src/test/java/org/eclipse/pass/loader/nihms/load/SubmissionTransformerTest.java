/*
 * Copyright 2023 Johns Hopkins University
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.pass.loader.nihms.client.NihmsPassClientService;
import org.eclipse.pass.loader.nihms.entrez.PmidLookup;
import org.eclipse.pass.loader.nihms.entrez.PubMedEntrezRecord;
import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.eclipse.pass.support.client.model.AggregatedDepositStatus;
import org.eclipse.pass.support.client.model.CopyStatus;
import org.eclipse.pass.support.client.model.Deposit;
import org.eclipse.pass.support.client.model.DepositStatus;
import org.eclipse.pass.support.client.model.Grant;
import org.eclipse.pass.support.client.model.Journal;
import org.eclipse.pass.support.client.model.Publication;
import org.eclipse.pass.support.client.model.Repository;
import org.eclipse.pass.support.client.model.RepositoryCopy;
import org.eclipse.pass.support.client.model.Source;
import org.eclipse.pass.support.client.model.Submission;
import org.eclipse.pass.support.client.model.SubmissionStatus;
import org.eclipse.pass.support.client.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for NIHMS Transformer code
 *
 * @author Karen Hanson
 */
@ExtendWith(MockitoExtension.class)
public class SubmissionTransformerTest {

    private static final String grantId = "1";
    private static final String submissionId = "1";
    private static final String nihmsRepositoryId = "1";
    private static final String journalId = "1";
    private static final String publicationId = "1";
    private static final String userId = "1";

    private static final String nihmsId = "1234567";
    private static final String pmcId = "9876543";
    private static final String nihmsDate = "2018-12-12 13:14:15";

    //PubMedEntrezRecord fields
    private static final String doi = "https://doi.org/10.001/0101ab";
    private static final String pmid = "123456";
    private static final String title = "Test Title";
    private static final String issue = "3";
    private static final String volume = "5";
    private static final String awardNumber = "AB 12345";

    private static final String pmcIdTemplateUrl = "https://example.com/pmc/pmc%s";
    private static final int stalledDays = 30;

    @Mock private NihmsPassClientService clientServiceMock;
    @Mock private PmidLookup pmidLookupMock;
    @Mock private PubMedEntrezRecord pubMedRecordMock;

    private NihmsPublicationToSubmission transformer;

    @BeforeEach
    public void init() {
        transformer = new NihmsPublicationToSubmission(clientServiceMock, pmidLookupMock);
        ReflectionTestUtils.setField(transformer, "nihmsRepositoryId", nihmsRepositoryId);
        ReflectionTestUtils.setField(transformer, "pmcUrlTemplate", pmcIdTemplateUrl);
        ReflectionTestUtils.setField(transformer, "stalledDays", stalledDays);
    }

    /**
     * Tests the scenario where there is no current Publication or Submission in PASS for the article, and a
     * new RepositoryCopy is needed. The returned object should have a Publication, Submission and RepositoryCopy
     * objects all without an ID
     */
    @Test
    public void testTransformNewPubNewSubNewRepoCopy() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.IN_PROCESS, pmid, null, nihmsDate, 2);

        Grant grant = newTestGrant();
        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(grant);
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(null);
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(null);
        when(clientServiceMock.findPublicationByDoi(doi, pmid)).thenReturn(null);
        when(clientServiceMock.readRepository(nihmsRepositoryId)).thenReturn(new Repository(nihmsRepositoryId));

        when(pmidLookupMock.retrievePubMedRecord(pmid)).thenReturn(pubMedRecordMock);

        when(pubMedRecordMock.getDoi()).thenReturn(doi);
        when(pubMedRecordMock.getIssue()).thenReturn(issue);
        when(pubMedRecordMock.getVolume()).thenReturn(volume);
        when(pubMedRecordMock.getTitle()).thenReturn(title);

        SubmissionDTO dto = transformer.transform(pub);

        checkPmrValues(dto);
        assertEquals(nihmsRepositoryId, dto.getSubmission().getRepositories().get(0).getId());

        assertNull(dto.getPublication().getId());
        assertNull(dto.getSubmission().getId());
        assertNull(dto.getRepositoryCopy().getId());
        assertEquals(CopyStatus.IN_PROGRESS, dto.getRepositoryCopy().getCopyStatus());
        assertEquals("NIHMS" + nihmsId, dto.getRepositoryCopy().getExternalIds().get(0));
        assertEquals(1, dto.getRepositoryCopy().getExternalIds().size());
        assertNull(dto.getRepositoryCopy().getAccessUrl());
        assertEquals(true, dto.getSubmission().getSubmitted());
        assertEquals(ZonedDateTime.of(2018, 12, 12, 0, 0, 0, 0, ZoneId.of("UTC")),
            dto.getSubmission().getSubmittedDate());
        assertNull(dto.getDeposit());
    }

    /**
     * Tests the scenario where NIHMS has been waiting on the submitter or reviewer for long enough that the
     * new RepositoryCopy is stalled
     */
    @Test
    public void testTransformNewStalledRepoCopy() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.AWAITING_USER, pmid, null, nihmsDate, stalledDays);

        Grant grant = newTestGrant();
        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(grant);
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(newTestPublication());
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(newTestSubmission()));
        when(clientServiceMock.readRepository(nihmsRepositoryId)).thenReturn(new Repository(nihmsRepositoryId));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(CopyStatus.STALLED, dto.getRepositoryCopy().getCopyStatus());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, dto.getSubmission().getSubmissionStatus());
    }

    /**
     * Tests the scenario where there is already a Publication and Submission in PASS for the article,
     * but now there is a complete repo copy
     */
    @Test
    public void testTransformUpdatePubUpdateSubNewCompleteRepoCopy() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();

        List<Submission> submissions = new ArrayList<>();
        submissions.add(submission);

        Grant grant = newTestGrant();
        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(grant);

        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publication.getId(), grant.getPi().getId()))
                .thenReturn(submissions);
        when(clientServiceMock.readRepository(nihmsRepositoryId)).thenReturn(new Repository(nihmsRepositoryId));

        SubmissionDTO dto = transformer.transform(pub);

        checkPmrValues(dto);
        assertEquals(nihmsRepositoryId, dto.getSubmission().getRepositories().get(0).getId());

        assertEquals(true, dto.getSubmission().getSubmitted());
        assertNotNull(dto.getSubmission().getSubmittedDate());

        assertNull(dto.getRepositoryCopy().getId());
        assertEquals(CopyStatus.COMPLETE, dto.getRepositoryCopy().getCopyStatus());
        assertTrue(dto.getRepositoryCopy().getExternalIds().contains("NIHMS" + nihmsId));
        assertTrue(dto.getRepositoryCopy().getExternalIds().contains("PMC" + pmcId));
        assertEquals(2, dto.getRepositoryCopy().getExternalIds().size());
        assertEquals("https://example.com/pmc/pmcPMC" + pmcId, dto.getRepositoryCopy().getAccessUrl().toString());

    }

    /**
     * Tests the scenario where there is a Deposit with a reference to a NihmsId. There will already
     * be a Submission, Publication, and RepositoryCopy.
     */
    @Test
    public void testTransformWithNihmsIdDepositStatusRef() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();

        // Assume no DOI was given
        publication.setDoi(null);
        // No PMID because it comes through PASS
        publication.setPmid(null);

        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        submission.setSource(Source.PASS);
        submission.setSubmissionStatus(SubmissionStatus.SUBMITTED);
        submission.setAggregatedDepositStatus(AggregatedDepositStatus.IN_PROGRESS);

        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.IN_PROGRESS);
        Deposit deposit = newTestDeposit(submission, rc);

        List<Submission> submissions = new ArrayList<>();
        submissions.add(submission);

        Grant grant = newTestGrant();
        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(grant);
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(null);

        when(pmidLookupMock.retrievePubMedRecord(pmid)).thenReturn(pubMedRecordMock);
        when(pubMedRecordMock.getDoi()).thenReturn(doi);

        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publication.getId(), grant.getPi().getId()))
                .thenReturn(submissions);

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(title, dto.getPublication().getTitle());
        assertEquals(volume, dto.getPublication().getVolume());
        assertEquals(issue, dto.getPublication().getIssue());
        assertEquals(pmid, dto.getPublication().getPmid());
        assertEquals(doi, dto.getPublication().getDoi());
        assertEquals(grantId, dto.getSubmission().getGrants().get(0).getId());
        assertEquals(Source.PASS, dto.getSubmission().getSource());
        assertEquals(userId, dto.getSubmission().getSubmitter().getId());
        assertEquals(nihmsRepositoryId, dto.getSubmission().getRepositories().get(0).getId());

        assertEquals(true, dto.getSubmission().getSubmitted());
        assertNotNull(dto.getSubmission().getSubmittedDate());

        assertEquals(CopyStatus.COMPLETE, dto.getRepositoryCopy().getCopyStatus());
        assertTrue(dto.getRepositoryCopy().getExternalIds().contains("NIHMS" + nihmsId));
        assertTrue(dto.getRepositoryCopy().getExternalIds().contains("PMC" + pmcId));
        assertEquals(2, dto.getRepositoryCopy().getExternalIds().size());

        assertEquals(SubmissionStatus.COMPLETE, dto.getSubmission().getSubmissionStatus());
        assertEquals(DepositStatus.ACCEPTED, dto.getDeposit().getDepositStatus());
        assertTrue(dto.doUpdateDeposit());
        assertEquals(AggregatedDepositStatus.IN_PROGRESS, dto.getSubmission().getAggregatedDepositStatus());
    }

    /**
     * Tests the scenario where the Publication is found by PMID and a Deposit made through PASS has the NIHMS ID.
     * The status of the Deposit follows the manuscript.
     */
    @Test
    public void testTransformPmidInPassUpdatesDeposit() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        submission.setSource(Source.PASS);
        submission.setSubmissionStatus(SubmissionStatus.COMPLETE);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.COMPLETE);
        rc.setExternalIds(new ArrayList<>(List.of("NIHMS" + nihmsId, "PMC" + pmcId)));
        Deposit deposit = newTestDeposit(submission, rc);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(DepositStatus.ACCEPTED, dto.getDeposit().getDepositStatus());
        assertTrue(dto.doUpdateDeposit());
        assertTrue(dto.doUpdate());
        //nothing else changed
        assertFalse(dto.doUpdatePublication());
        assertFalse(dto.doUpdateRepositoryCopy());
        assertFalse(dto.doUpdateSubmission());
        verifyNoInteractions(pmidLookupMock);
    }

    /**
     * A Deposit with the NIHMS ID that belongs to another Publication than the one with the PMID is left alone
     */
    @Test
    public void testTransformDepositOfOtherPublicationNotUpdated() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setSubmissionStatus(SubmissionStatus.COMPLETE);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.COMPLETE);
        rc.setExternalIds(new ArrayList<>(List.of("NIHMS" + nihmsId, "PMC" + pmcId)));

        Submission otherSubmission = new Submission("other-submission");
        otherSubmission.setPublication(new Publication("other-publication"));
        Deposit deposit = newTestDeposit(otherSubmission, null);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(publicationId, dto.getPublication().getId());
        assertNull(dto.getDeposit());
        assertEquals(DepositStatus.SUBMITTED, deposit.getDepositStatus());
        assertFalse(dto.doUpdate());
    }

    /**
     * A record that does not change anything in PASS does not flag anything for update, so that a file can be
     * loaded again without writing to PASS
     */
    @Test
    public void testTransformNothingChanged() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setSubmissionStatus(SubmissionStatus.COMPLETE);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.COMPLETE);
        rc.setExternalIds(new ArrayList<>(List.of("NIHMS" + nihmsId, "PMC" + pmcId)));

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(submissionId, dto.getSubmission().getId());
        assertEquals(SubmissionStatus.COMPLETE, dto.getSubmission().getSubmissionStatus());
        assertFalse(dto.doUpdateSubmission());
        assertFalse(dto.doUpdate());
    }

    /**
     * The Submission is flagged for update when its status changes with the RepositoryCopy
     */
    @Test
    public void testTransformSubmissionStatusChanged() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setSubmissionStatus(SubmissionStatus.NEEDS_ATTENTION);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.STALLED);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(CopyStatus.COMPLETE, dto.getRepositoryCopy().getCopyStatus());
        assertEquals(SubmissionStatus.COMPLETE, dto.getSubmission().getSubmissionStatus());
        assertTrue(dto.doUpdateSubmission());
    }

    /**
     * A manuscript that is not submitted to NIHMS yet and is not in PASS is skipped, nothing is created
     */
    @Test
    public void testTransformNotSubmittedNotInPassSkipped() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.NOT_SUBMITTED, pmid, null, null, 3);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(null);
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(null);

        assertThrows(NihmsRowSkippedException.class, () -> transformer.transform(pub));

        verify(clientServiceMock, never()).createPublication(any());
        verifyNoInteractions(pmidLookupMock);
    }

    /**
     * A manuscript that is not submitted to NIHMS yet is skipped when its Publication is in PASS without a
     * RepositoryCopy for NIHMS. No RepositoryCopy is created and the Submission of the PI is not looked at.
     */
    @Test
    public void testTransformNotSubmittedNoRepoCopySkipped() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.NOT_SUBMITTED, pmid, null, null, stalledDays + 5);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(newTestPublication());
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(null);

        assertThrows(NihmsRowSkippedException.class, () -> transformer.transform(pub));

        verify(clientServiceMock, never()).findSubmissionsByPublicationAndUserId(any(), any());
    }

    /**
     * A manuscript that is not submitted to NIHMS yet updates the RepositoryCopy and Submission of an earlier load
     */
    @Test
    public void testTransformNotSubmittedUpdatesExisting() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.NOT_SUBMITTED, pmid, null, null, stalledDays + 5);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setSubmissionStatus(SubmissionStatus.SUBMITTED);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.ACCEPTED);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals("rc1", dto.getRepositoryCopy().getId());
        assertEquals(CopyStatus.STALLED, dto.getRepositoryCopy().getCopyStatus());
        assertEquals(submissionId, dto.getSubmission().getId());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, dto.getSubmission().getSubmissionStatus());
        assertTrue(dto.doUpdateSubmission());
    }

    /**
     * A manuscript that is not submitted to NIHMS yet does not create a Submission for a PI who does not have one,
     * even when the Publication has a RepositoryCopy
     */
    @Test
    public void testTransformNotSubmittedNoSubmissionSkipped() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.NOT_SUBMITTED, pmid, null, null, 3);

        Publication publication = newTestPublication();
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.ACCEPTED);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId)).thenReturn(List.of());

        assertThrows(NihmsRowSkippedException.class, () -> transformer.transform(pub));
    }

    /**
     * A manuscript deposited through PASS that NIHMS reports as not submitted yet does not get a RepositoryCopy
     */
    @Test
    public void testTransformNotSubmittedMatchesDeposit() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.NOT_SUBMITTED, null, null, null, 3);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        Deposit deposit = newTestDeposit(submission, null);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(null);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertNull(dto.getRepositoryCopy());
        assertEquals(submissionId, dto.getSubmission().getId());
        assertEquals(DepositStatus.SUBMITTED, dto.getDeposit().getDepositStatus());
        assertFalse(dto.doUpdate());
    }

    /**
     * Tests the scenario where NIHMS has not assigned a PMID yet and a Deposit made through PASS has the NIHMS ID.
     * The Submission of the Deposit was not made by the PI of the grant. The Publication, Submission and
     * RepositoryCopy of the Deposit are used, and nothing is looked up by PMID.
     */
    @Test
    public void testTransformNoPmidMatchesDeposit() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.AWAITING_USER, null, null, nihmsDate, stalledDays + 10);

        Publication publication = newTestPublication();
        publication.setPmid(null);

        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        submission.setSource(Source.PASS);
        submission.setSubmitter(new User("another-user"));

        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.ACCEPTED);
        Deposit deposit = newTestDeposit(submission, rc);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId)).thenReturn(List.of());
        when(clientServiceMock.readSubmission(submissionId)).thenReturn(submission);

        SubmissionDTO dto = transformer.transform(pub);

        verify(clientServiceMock, never()).findPublicationByPmid(any());
        verify(clientServiceMock, never()).createPublication(any());
        verifyNoInteractions(pmidLookupMock);

        assertEquals(publicationId, dto.getPublication().getId());
        assertNull(dto.getPublication().getPmid());
        assertFalse(dto.doUpdatePublication());

        assertEquals(submissionId, dto.getSubmission().getId());
        assertEquals(Source.PASS, dto.getSubmission().getSource());
        assertEquals("another-user", dto.getSubmission().getSubmitter().getId());

        assertEquals("rc1", dto.getRepositoryCopy().getId());
        assertEquals(CopyStatus.STALLED, dto.getRepositoryCopy().getCopyStatus());
        assertTrue(dto.getRepositoryCopy().getExternalIds().contains("NIHMS" + nihmsId));

        //the Deposit already has the status, only the RepositoryCopy changes
        assertEquals(DepositStatus.SUBMITTED, dto.getDeposit().getDepositStatus());
        assertFalse(dto.doUpdateDeposit());
        assertTrue(dto.doUpdateRepositoryCopy());
        assertTrue(dto.doUpdate());
    }

    /**
     * A record without a PMID that does not match a Deposit in PASS is skipped, nothing is created
     */
    @Test
    public void testTransformNoPmidNoDepositSkipped() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.IN_PROCESS, null, null, nihmsDate, 1);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(null);

        assertThrows(NihmsRowSkippedException.class, () -> transformer.transform(pub));

        verify(clientServiceMock, never()).createPublication(any());
        verifyNoInteractions(pmidLookupMock);
    }

    /**
     * Tests the scenario where a manuscript deposited through PASS was removed from NIHMS processing. The
     * RepositoryCopy and Deposit are rejected.
     */
    @Test
    public void testTransformRemovedMatchesDeposit() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.REMOVED, null, null, null, 15);

        Publication publication = newTestPublication();
        publication.setPmid(null);
        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        submission.setSource(Source.PASS);
        RepositoryCopy rc = newTestRepositoryCopy(publication, CopyStatus.IN_PROGRESS);
        Deposit deposit = newTestDeposit(submission, rc);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(rc);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertEquals(CopyStatus.REJECTED, dto.getRepositoryCopy().getCopyStatus());
        assertTrue(dto.doUpdateRepositoryCopy());
        assertEquals(DepositStatus.REJECTED, dto.getDeposit().getDepositStatus());
        assertTrue(dto.doUpdateDeposit());
        assertEquals(SubmissionStatus.NEEDS_ATTENTION, dto.getSubmission().getSubmissionStatus());
        assertEquals(Source.PASS, dto.getSubmission().getSource());
    }

    /**
     * A removed manuscript whose Deposit has no RepositoryCopy does not get one
     */
    @Test
    public void testTransformRemovedDoesNotCreateRepoCopy() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.REMOVED, null, null, null, 15);

        Publication publication = newTestPublication();
        Submission submission = newTestSubmission();
        submission.setPublication(publication);
        Deposit deposit = newTestDeposit(submission, null);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(deposit);
        when(clientServiceMock.findNihmsRepositoryCopyForPubId(publicationId)).thenReturn(null);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publicationId, userId))
                .thenReturn(List.of(submission));

        SubmissionDTO dto = transformer.transform(pub);

        assertNull(dto.getRepositoryCopy());
        assertEquals(DepositStatus.REJECTED, dto.getDeposit().getDepositStatus());
        assertTrue(dto.doUpdate());
    }

    /**
     * A removed manuscript that is not in PASS is skipped even if it has a PMID, nothing is created
     */
    @Test
    public void testTransformRemovedNotInPassSkipped() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.REMOVED, pmid, null, nihmsDate, 15);

        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(newTestGrant());
        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(null);
        when(clientServiceMock.findNihmsDepositbyNihmsId(nihmsId)).thenReturn(null);

        assertThrows(NihmsRowSkippedException.class, () -> transformer.transform(pub));

        verify(clientServiceMock, never()).createPublication(any());
        verifyNoInteractions(pmidLookupMock);
    }

    /**
     * Tests the scenario where there is already a Publication and an unsubmitted Submission in PASS for the
     * article that does not include the grant or the NIHMS repository. The grant and repository are added to
     * the Submission, and it becomes submitted because NIHMS has the manuscript.
     */
    @Test
    public void testTransformUpdatePubAddGrantRepoToSub() throws Exception {
        NihmsPublication pub = newTestPub(NihmsStatus.IN_PROCESS, pmid, null, null, 1);

        Publication publication = newTestPublication();

        Submission submission = newTestSubmission();
        submission.setSubmitted(false);
        submission.setSubmittedDate(null);
        //no repos or grants yet
        submission.setRepositories(new ArrayList<>());
        submission.setGrants(new ArrayList<>());

        List<Submission> submissions = new ArrayList<>();
        submissions.add(submission);

        Grant grant = newTestGrant();
        when(clientServiceMock.findMostRecentGrantByAwardNumber(awardNumber)).thenReturn(grant);

        when(clientServiceMock.findPublicationByPmid(pmid)).thenReturn(publication);
        when(clientServiceMock.findSubmissionsByPublicationAndUserId(publication.getId(), grant.getPi().getId()))
                .thenReturn(submissions);
        when(clientServiceMock.readGrant(grantId)).thenReturn(grant);
        when(clientServiceMock.readRepository(nihmsRepositoryId)).thenReturn(new Repository(nihmsRepositoryId));

        SubmissionDTO dto = transformer.transform(pub);

        checkPmrValues(dto);

        assertEquals(true, dto.getSubmission().getSubmitted());
        assertEquals(nihmsRepositoryId, dto.getSubmission().getRepositories().get(0).getId());
        assertEquals(grant.getId(), dto.getSubmission().getGrants().get(0).getId());
        //the record has no submission date
        assertNull(dto.getSubmission().getSubmittedDate());
        assertEquals(CopyStatus.ACCEPTED, dto.getRepositoryCopy().getCopyStatus());
    }

    /**
     * Makes sure the record is skipped if no matching grant is found for the Award Number
     */
    @Test
    public void testTransformNoMatchingGrantSkipped() throws IOException {
        when(clientServiceMock.findMostRecentGrantByAwardNumber(any())).thenReturn(null);

        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, pmid, pmcId, nihmsDate, 0);

        Exception exception = assertThrows(NihmsRowSkippedException.class, () -> {
            transformer.transform(pub);
        });

        String expectedMessage = "No Grant matching award number";
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    private void checkPmrValues(SubmissionDTO dto) {
        assertEquals(title, dto.getPublication().getTitle());
        assertEquals(volume, dto.getPublication().getVolume());
        assertEquals(issue, dto.getPublication().getIssue());
        assertEquals(pmid, dto.getPublication().getPmid());
        assertEquals(doi, dto.getPublication().getDoi());
        assertEquals(grantId, dto.getSubmission().getGrants().get(0).getId());
        assertEquals(Source.OTHER, dto.getSubmission().getSource());
        assertEquals(userId, dto.getSubmission().getSubmitter().getId());
    }

    private Grant newTestGrant() throws Exception {
        User user = new User(userId);
        Grant grant = new Grant(grantId);
        grant.setPi(user);
        grant.setAwardNumber(awardNumber);
        return grant;
    }

    private Publication newTestPublication() throws Exception {
        Journal journal = new Journal(journalId);
        Publication publication = new Publication(publicationId);
        publication.setPmid(pmid);
        publication.setDoi(doi);
        publication.setTitle(title);
        publication.setJournal(journal);
        publication.setVolume(volume);
        publication.setIssue(issue);
        return publication;
    }

    private Submission newTestSubmission() throws Exception {
        Submission submission = new Submission(submissionId);
        Publication publication = new Publication(publicationId);
        User user = new User(userId);

        List<Grant> grants = new ArrayList<>();
        Grant grant = new Grant(grantId);
        grants.add(grant);

        submission.setGrants(grants);
        submission.setSource(Source.OTHER);
        submission.setSubmitted(true);
        submission.setSubmittedDate(ZonedDateTime.now());
        submission.setPublication(publication);

        Repository repository = new Repository(nihmsRepositoryId);
        List<Repository> repositories = new ArrayList<>();
        repositories.add(repository);
        submission.setRepositories(repositories);

        submission.setSubmitter(user);

        return submission;
    }

    private RepositoryCopy newTestRepositoryCopy(Publication publication, CopyStatus copyStatus) {
        RepositoryCopy rc = new RepositoryCopy("rc1");
        rc.setPublication(publication);
        rc.setCopyStatus(copyStatus);
        rc.setRepository(new Repository(nihmsRepositoryId));
        return rc;
    }

    private Deposit newTestDeposit(Submission submission, RepositoryCopy rc) {
        Deposit deposit = new Deposit("deposit1");
        deposit.setDepositStatusRef(NihmsPassClientService.NIHMS_DEP_STATUS_REF_PREFIX + nihmsId);
        deposit.setSubmission(submission);
        deposit.setRepositoryCopy(rc);
        deposit.setDepositStatus(DepositStatus.SUBMITTED);
        return deposit;
    }

    private NihmsPublication newTestPub(NihmsStatus status, String pmid, String pmcId, String date,
                                        int daysInStatus) {
        return new NihmsPublication(status, pmid, awardNumber, nihmsId, pmcId, date, date, date, title,
                                    daysInStatus);
    }

}
