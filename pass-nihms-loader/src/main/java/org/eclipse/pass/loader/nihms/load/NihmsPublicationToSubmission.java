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

import static org.eclipse.pass.support.client.SubmissionStatusCalculator.calculatePostSubmissionStatus;

import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.pass.loader.nihms.client.NihmsPassClientService;
import org.eclipse.pass.loader.nihms.entrez.PmidLookup;
import org.eclipse.pass.loader.nihms.entrez.PubMedEntrezRecord;
import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Does the heavy lifting of data transform work, converting a NihmsPublication to a
 * NihmsSubmissionDTO (submission + deposits) for loading to the database
 *
 * @author Karen Hanson
 */
@Component
public class NihmsPublicationToSubmission {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsPublicationToSubmission.class);

    private static final DateTimeFormatter NIHMS_CSV_DATE_FORMAT =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String NOT_SUBMITTED_MSG = "Not submitted to NIHMS yet and not in PASS";

    private final NihmsPassClientService clientService;
    private final PmidLookup pmidLookup;

    @Value("${nihmsetl.repository.id}")
    private String nihmsRepositoryId;

    @Value("${nihmsetl.pmcurl.template}")
    private String pmcUrlTemplate;

    @Value("${nihmsetl.stalled.days}")
    private int stalledDays;

    /**
     * Constructor initiates with the required NIHMS Client Service and PMID lookup
     * Useful to pass in an existing clientService to reuse cache
     *
     * @param clientService PASS client
     * @param pmidLookup    Entrez client
     */
    public NihmsPublicationToSubmission(NihmsPassClientService clientService, PmidLookup pmidLookup) {
        this.pmidLookup = pmidLookup;
        this.clientService = clientService;
    }

    /**
     * Does the heavy lifting of converting a NihmsPublication record into the NihmsSubmissionDTO
     * that is needed for the NihmsLoader
     *
     * @param pub the publication
     * @return the DTO, never {@code null}
     * @throws IOException if there is a problem with the lookup of the publication, repository, submission
     * @throws NihmsRowSkippedException if the record does not apply to PASS: its grant is not in PASS, it has no
     *                                  PMID and does not match a PASS Deposit, or it is not in PASS and was
     *                                  either removed from NIHMS processing or not submitted to NIHMS yet
     */
    public SubmissionDTO transform(NihmsPublication pub) throws IOException {
        //matching grant uri is a requirement for all nihms submissions
        Grant grant = clientService.findMostRecentGrantByAwardNumber(pub.getGrantNumber());
        if (grant == null) {
            throw new NihmsRowSkippedException(
                String.format("No Grant matching award number \"%s\" was found", pub.getGrantNumber()));
        }

        //this stage will be all about building up the DTO
        SubmissionDTO submissionDTO = new SubmissionDTO();
        submissionDTO.setGrantId(grant.getId());

        Publication publication = retrieveOrCreatePublication(pub, submissionDTO);
        submissionDTO.setPublication(publication);

        RepositoryCopy repoCopy = retrieveOrCreateRepositoryCopy(pub, publication, submissionDTO);
        submissionDTO.setRepositoryCopy(repoCopy);

        Submission submission = retrieveOrCreateSubmission(publication, grant, repoCopy, pub, submissionDTO);
        submissionDTO.setSubmission(submission);

        return submissionDTO;
    }

    //****************************************************
    //
    //  Deals with Publication
    //
    //****************************************************

    private Publication retrieveOrCreatePublication(NihmsPublication nihmsPub, SubmissionDTO submissionDTO)
        throws IOException {
        //use pmid to get additional metadata from Entrez. Need this for DOI, maybe other fields too
        String pmid = nihmsPub.getPmid();
        String doi = null;
        PubMedEntrezRecord pubmedRecord = null;

        Publication publication = nihmsPub.hasPmid() ? clientService.findPublicationByPmid(pmid) : null;

        // Check for a deposit made through PASS which matches the nihms id. The status of the Deposit follows the
        // manuscript, also when its Publication was already found by PMID
        Deposit deposit = clientService.findNihmsDepositbyNihmsId(nihmsPub.getRawNihmsId());
        if (deposit != null) {
            Publication depositPublication = deposit.getSubmission().getPublication();
            if (publication == null) {
                publication = depositPublication;
            }
            if (publication.getId().equals(depositPublication.getId())) {
                LOG.info("Deposit found for PMID {} using NIHMS ID {} lookup.", nihmsPub.getPmid(),
                    nihmsPub.getRawNihmsId());
                submissionDTO.setDeposit(deposit);
                DepositStatus depositStatus = calcDepositStatus(nihmsPub.getNihmsStatus());
                if (deposit.getDepositStatus() != depositStatus) {
                    deposit.setDepositStatus(depositStatus);
                    submissionDTO.setUpdateDeposit(true);
                }
            } else {
                LOG.warn("Deposit {} has NIHMS ID {} and belongs to Publication {}, but PMID {} of the NIHMS record "
                    + "is the PMID of Publication {}. The Deposit was not updated, the data should be checked.",
                    deposit.getId(), nihmsPub.getRawNihmsId(), depositPublication.getId(), pmid,
                    publication.getId());
            }
        }

        if (!nihmsPub.hasPmid()) {
            // Without a PMID the only way to tie the manuscript to PASS is a Deposit with its NIHMS ID
            if (publication == null) {
                throw new NihmsRowSkippedException("No PMID assigned and no PASS Deposit has the NIHMS ID");
            }
            return publication;
        }

        if (publication == null && nihmsPub.getNihmsStatus() == NihmsStatus.REMOVED) {
            throw new NihmsRowSkippedException("Removed from NIHMS processing and not in PASS");
        }
        if (publication == null && nihmsPub.isNotSubmitted()) {
            throw new NihmsRowSkippedException(NOT_SUBMITTED_MSG);
        }

        // get missing information from Entrez, if necessary
        if (publication == null || StringUtils.isEmpty(publication.getDoi())) {
            //NOTE: if this returns null, the request succeeded, but Entrez could not match the record so we should
            // proceed without one.
            //A RuntimeException would be thrown and the transform would fail if there was e.g. a config or
            // connection problem.
            pubmedRecord = pmidLookup.retrievePubMedRecord(pmid);
            if (pubmedRecord != null) {
                doi = pubmedRecord.getDoi();
            }
        }

        // if there is no match pmid in database, check if there is a match for doi
        if (publication == null && StringUtils.isNotEmpty(doi)) {
            publication = clientService.findPublicationByDoi(doi, pmid);
        }

        if (publication == null) {
            publication = initiateNewPublication(nihmsPub, pubmedRecord);
            submissionDTO.setUpdatePublication(true);
        } else {
            if (StringUtils.isEmpty(publication.getDoi()) && StringUtils.isNotEmpty(doi)) {
                publication.setDoi(doi);
                submissionDTO.setUpdatePublication(true);
            }
            if (StringUtils.isEmpty(publication.getPmid())) {
                publication.setPmid(pmid);
                submissionDTO.setUpdatePublication(true);
            }
        }

        return publication;
    }

    /**
     * The status of a Deposit made through PASS, from the status of its manuscript in NIHMS
     */
    private static DepositStatus calcDepositStatus(NihmsStatus nihmsStatus) {
        return switch (nihmsStatus) {
            case COMPLETE -> DepositStatus.ACCEPTED;
            case REMOVED -> DepositStatus.REJECTED;
            case NOT_SUBMITTED, AWAITING_USER, IN_PROCESS -> DepositStatus.SUBMITTED;
        };
    }

    /**
     * Ideally, uses the record from Entrez to populate publication details, but in the absence of that
     * this will create a publication with what we have in the NihmsPublication
     *
     * @param nihmsPub the publication
     * @param pmr      the pubmed record
     * @return the Publication, never {@code null}
     */
    private Publication initiateNewPublication(NihmsPublication nihmsPub, PubMedEntrezRecord pmr) throws IOException {
        LOG.info("No existing publication found for PMID {} and NIHMS ID {}, initiating new Publication record",
                 nihmsPub.getPmid(), nihmsPub.getRawNihmsId());
        Publication publication = new Publication();

        publication.setPmid(nihmsPub.getPmid());

        if (pmr != null) {
            publication.setTitle(pmr.getTitle());
            publication.setDoi(pmr.getDoi());
            publication.setVolume(pmr.getVolume());
            publication.setIssue(pmr.getIssue());
        } else {
            publication.setTitle(nihmsPub.getArticleTitle());
        }
        clientService.createPublication(publication);
        return publication;
    }

    //****************************************************
    //
    //  Deals with RepositoryCopy
    //
    //****************************************************

    private RepositoryCopy retrieveOrCreateRepositoryCopy(NihmsPublication pub, Publication publication,
                                                          SubmissionDTO submissionDTO)
            throws IOException {
        String publicationId = publication.getId();
        RepositoryCopy repoCopy = null;
        if (publicationId != null) {
            repoCopy = clientService.findNihmsRepositoryCopyForPubId(publicationId);
        }
        if (repoCopy == null) {
            //a manuscript that is not submitted to NIHMS yet only updates what is in PASS already: the
            // RepositoryCopy of an earlier load, or a Deposit made through PASS
            if (pub.isNotSubmitted() && submissionDTO.getDeposit() == null) {
                throw new NihmsRowSkippedException(NOT_SUBMITTED_MSG);
            }
            //a manuscript removed from NIHMS processing never becomes a copy in the repository, and one that is
            // not submitted yet is not a copy so far
            if (pub.getNihmsStatus() != NihmsStatus.REMOVED && !pub.isNotSubmitted()) {
                repoCopy = initiateNewRepositoryCopy(pub, publication);
                submissionDTO.setUpdateRepositoryCopy(true);
            }
        } else {
            //check external ids are updated
            List<String> externalIds = repoCopy.getExternalIds();
            String pmcId = pub.getPmcId();
            if (StringUtils.isNotEmpty(pmcId) && !externalIds.contains(pmcId)) {
                externalIds.add(pmcId);
                repoCopy.setAccessUrl(createAccessUrl(pmcId));
                submissionDTO.setUpdateRepositoryCopy(true);
            }
            String nihmsId = pub.getNihmsId();
            if (StringUtils.isNotEmpty(nihmsId) && !externalIds.contains(nihmsId)) {
                externalIds.add(nihmsId);
                submissionDTO.setUpdateRepositoryCopy(true);
            }
            repoCopy.setExternalIds(externalIds);

            //check if copystatus changed, but do not change from completed to something else, this indicates a data
            // issue.
            CopyStatus copyStatus = repoCopy.getCopyStatus();
            CopyStatus newCopyStatus = calcRepoCopyStatus(pub, copyStatus, stalledDays);

            if (copyStatus == null || !copyStatus.equals(newCopyStatus)) {
                repoCopy.setCopyStatus(newCopyStatus);
                submissionDTO.setUpdateRepositoryCopy(true);
            }
        }
        return repoCopy;
    }

    private RepositoryCopy initiateNewRepositoryCopy(NihmsPublication pub, Publication publication)
        throws IOException {
        RepositoryCopy repositoryCopy = new RepositoryCopy();
        LOG.info("NIHMS RepositoryCopy record needed for PMID {} and NIHMS ID {}, initiating new RepositoryCopy record",
                 pub.getPmid(), pub.getRawNihmsId());
        repositoryCopy.setPublication(publication);
        repositoryCopy.setCopyStatus(calcRepoCopyStatus(pub, null, stalledDays));
        repositoryCopy.setRepository(clientService.readRepository(nihmsRepositoryId));

        List<String> externalIds = new ArrayList<String>();
        String pmcId = pub.getPmcId();
        if (StringUtils.isNotEmpty(pmcId)) {
            externalIds.add(pmcId);
            repositoryCopy.setAccessUrl(createAccessUrl(pmcId));
        }
        if (StringUtils.isNotEmpty(pub.getNihmsId())) {
            externalIds.add(pub.getNihmsId());
        }
        repositoryCopy.setExternalIds(externalIds);

        return repositoryCopy;
    }

    private URI createAccessUrl(String pmcId) {
        URI accessUrl = null;
        try {
            accessUrl = new URI(String.format(pmcUrlTemplate, pmcId));
        } catch (Exception ex) {
            throw new RuntimeException(String.format("Could not create PMCID URL from using ID {}", pmcId), ex);
        }
        return accessUrl;
    }

    //****************************************************
    //
    //  Deals with Submission
    //
    //****************************************************

    /**
     * Find the Submission of a user for a Publication which the NIHMS record belongs to. This is the Submission
     * to the NIHMS repository if there is one. Otherwise it is the first Submission which was not submitted yet,
     * and the NIHMS repository is added to it.
     *
     * @return the Submission, {@code null} if the user does not have a suitable Submission for the Publication
     */
    private Submission findSubmissionOfPi(String publicationId, String userId, SubmissionDTO submissionDTO)
        throws IOException {
        List<Submission> submissions = clientService.findSubmissionsByPublicationAndUserId(publicationId, userId);
        if (CollectionUtils.isEmpty(submissions)) {
            return null;
        }

        // is there already a nihms submission in the system for this publication? if so add to it instead of
        // making a new one
        List<Submission> nihmsSubmissions = submissions.stream()
                .filter(s -> s.getRepositories().stream()
                        .anyMatch(repo -> nihmsRepositoryId.equals(repo.getId()))).toList();

        if (nihmsSubmissions.size() == 1) {
            return nihmsSubmissions.get(0);
        }
        if (nihmsSubmissions.size() > 1) { //something wrong with the data
            String msg = String.format(
                "2 or more submissions, including %s and %s, contain a reference to the NIHMS repository. "
                + "Only one Submission should contain a reference. Please check the data before "
                + "reloading the record.", nihmsSubmissions.get(0).getId(), nihmsSubmissions.get(1).getId());
            throw new RuntimeException(msg);
        }

        // no existing submission for nihms repo, lets see if we can find an appropriate submission
        // to add repository to instead of creating a new one. First one found will do
        Submission submission = submissions.stream().filter(s -> !s.getSubmitted()).findFirst().orElse(null);
        if (submission != null) {
            List<Repository> repositories = submission.getRepositories();
            repositories.add(clientService.readRepository(nihmsRepositoryId));
            submission.setRepositories(repositories);
            submissionDTO.setUpdateSubmission(true);
        }
        return submission;
    }

    private Submission retrieveOrCreateSubmission(Publication publication, Grant grant, RepositoryCopy repoCopy,
                                                  NihmsPublication pub, SubmissionDTO submissionDTO)
        throws IOException {
        String publicationId = publication.getId();
        NihmsStatus nihmsStatus = pub.getNihmsStatus();
        String submissionDate = pub.getSubmissionDate();
        boolean hasRepoCopy = repoCopy != null;
        String grantId = grant.getId();

        //no point in doing this unless there was previously a publication - no publication, no existing submission!
        Submission submission = publicationId == null ? null
            : findSubmissionOfPi(publicationId, grant.getPi().getId(), submissionDTO);

        // the record matched a Deposit made through PASS, but its Submission was not submitted by the PI of the grant
        if (submission == null && submissionDTO.getDeposit() != null) {
            submission = clientService.readSubmission(submissionDTO.getDeposit().getSubmission().getId());
        }

        if (submission == null) {
            if (nihmsStatus == NihmsStatus.REMOVED) {
                throw new NihmsRowSkippedException("Removed from NIHMS processing and no Submission in PASS");
            }
            if (pub.isNotSubmitted()) {
                throw new NihmsRowSkippedException("Not submitted to NIHMS yet and no Submission in PASS");
            }
            submission = initiateNewSubmission(grant, publication);
            submissionDTO.setUpdateSubmission(true);
        }

        // if there is only one repository listed on the submission (would be the nihms repo) and we have a
        // repoCopy, but the submission is not marked as submitted, set it as submitted and use the NIHMS submission
        // date as submitted date.  When a submission is set to submitted by this transform process, it becomes
        // Source.OTHER regardless of where it started
        if (submission.getRepositories().size() == 1 && hasRepoCopy
            && !Boolean.TRUE.equals(submission.getSubmitted())) {
            submission.setSubmitted(true);
            submission.setSource(Source.OTHER);
            // in the absence of an alternative submittedDate, use the submission date from NIHMS data
            if (StringUtils.isNotEmpty(submissionDate)) {
                submission.setSubmittedDate(parseNihmsDate(submissionDate));
            }
            submissionDTO.setUpdateSubmission(true);
        }

        if (submission.getRepositories().size() == 1 && hasRepoCopy) {
            //if there is only one repo, can calculate status here, will be checked again later using database
            List<Repository> repositories = submission.getRepositories();
            List<String> repoIds = repositories.stream().map(r -> r.getId()).collect(Collectors.toList());
            SubmissionStatus newStatus = calculatePostSubmissionStatus(repoIds, null,
                                                                       Arrays.asList(repoCopy));
            //only a Submission that changes is written to PASS
            if (newStatus != submission.getSubmissionStatus()) {
                submission.setSubmissionStatus(newStatus);
                submissionDTO.setUpdateSubmission(true);
            }
        }

        // finally, make sure grant is in the list of the chosen submission
        List<Grant> grants = submission.getGrants();
        List<String> grantIds = grants.stream().map(g -> g.getId()).collect(Collectors.toList());
        if (!grantIds.contains(grantId)) {
            grants.add(clientService.readGrant(grantId));
            submission.setGrants(grants);
            submissionDTO.setUpdateSubmission(true);
        }
        return submission;
    }

    /**
     * NIHMS dates have a time but no time zone, so only the date is used, as the start of that day in UTC.
     */
    private static ZonedDateTime parseNihmsDate(String date) {
        return LocalDate.parse(date, NIHMS_CSV_DATE_FORMAT).atStartOfDay(ZoneId.of("UTC"));
    }

    private Submission initiateNewSubmission(Grant grant, Publication publication) throws IOException {
        LOG.info("No Submission to Repository {} found for Grant {}", nihmsRepositoryId, grant.getId());
        Submission submission = new Submission();

        submission.setPublication(publication);

        List<Repository> repositories = new ArrayList<>();
        Repository nihmsRepo = clientService.readRepository(nihmsRepositoryId);
        repositories.add(nihmsRepo);

        submission.setRepositories(repositories);

        List<Grant> grants = new ArrayList<>();
        grants.add(grant);
        submission.setGrants(grants);

        submission.setSource(Source.OTHER);
        submission.setAggregatedDepositStatus(null);
        submission.setSubmitted(false); // false by default, changes to true if there is a repoCopy
        submission.setSubmissionStatus(
            SubmissionStatus.MANUSCRIPT_REQUIRED); //manuscript-required by default, will change later if needed

        submission.setSubmitter(grant.getPi());

        return submission;
    }

    /**
     * Determines the status of the RepositoryCopy from the status of the manuscript in NIHMS.
     * <ul>
     *   <li>Available or under embargo in PMC: COMPLETE. A COMPLETE copy is never changed back.</li>
     *   <li>Removed from NIHMS processing: REJECTED</li>
     *   <li>NIHMS has been waiting on the submitter or reviewer for at least {@code stalledDays}: STALLED</li>
     *   <li>Otherwise IN_PROGRESS once there is an initial approval or tagging is complete, ACCEPTED before that</li>
     * </ul>
     * If the status registered in PASS is further along than NIHMS thinks we are, roll back to
     * what NIHMS says and log the fact as a warning.
     *
     * @param pub            the publication
     * @param currCopyStatus current RepositoryCopy CopyStatus
     * @param stalledDays    days NIHMS waits on a person before the copy is considered stalled
     * @return the new copy status, never {@code null}
     */
    public static CopyStatus calcRepoCopyStatus(NihmsPublication pub, CopyStatus currCopyStatus, int stalledDays) {
        if (pub.getNihmsStatus() == NihmsStatus.COMPLETE) {
            return CopyStatus.COMPLETE;
        }
        //do not let the status go back from COMPLETE - once it is COMPLETE any attempt to change status back is
        // probably bad data
        if (currCopyStatus == CopyStatus.COMPLETE) {
            LOG.warn(
                "A NIHMS record for a publication with PMID {} and NIHMS ID {} is attempting to change the status " +
                "of a COMPLETED Repository Copy. This may be due to two PMIDs being assigned to a single DOI, " +
                "so the data should be checked. The status will not be changed.", pub.getPmid(), pub.getRawNihmsId());
            return CopyStatus.COMPLETE;
        }

        CopyStatus newStatus;

        if (pub.getNihmsStatus() == NihmsStatus.REMOVED) {
            newStatus = CopyStatus.REJECTED;
        } else if (pub.isStalled(stalledDays)) {
            newStatus = CopyStatus.STALLED;
        } else if (pub.isTaggingComplete() || pub.hasInitialApproval()) {
            newStatus = CopyStatus.IN_PROGRESS;
        } else {
            newStatus = CopyStatus.ACCEPTED;
        }

        // if the current status in PASS implies we are further along than we really are, use the status according to
        // NIHMS but log a warning
        if (currCopyStatus == CopyStatus.IN_PROGRESS && newStatus == CopyStatus.ACCEPTED) {
            LOG.warn(
                "The status of the RepositoryCopy in PASS was at a later stage than the current NIHMS status " +
                "would imply. Rolled back from \"{}\" to \"{}\" for PMID {} and NIHMS ID {}", currCopyStatus,
                newStatus, pub.getPmid(), pub.getRawNihmsId());
        }

        return newStatus;
    }

}
