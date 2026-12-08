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
package org.eclipse.pass.loader.nihms.model;

import org.apache.commons.lang3.StringUtils;

/**
 * Light weight model for transferring data from the NIHMS institutional monitor CSV to processing.
 * There is one instance for each grant listed against a manuscript.
 *
 * @author Karen Hanson
 */
public class NihmsPublication {

    private static final String NIHMSID_PREFIX = "NIHMS";
    private static final String PMCID_PREFIX = "PMC";

    private final String pmid;
    private final String grantNumber;
    private final String nihmsId;
    private final String pmcId;
    private final String submissionDate;
    private final String initialApprovalDate;
    private final String taggingCompleteDate;
    private final String articleTitle;
    private final NihmsStatus nihmsStatus;
    private final int daysInCurrentStatus;

    /**
     * Constructor populates the fields for a NIHMS publication
     *
     * @param nihmsStatus Status of the manuscript, required
     * @param pmid PMID of publication, may be empty if not assigned yet
     * @param grantNumber Grant number of publication, required
     * @param nihmsId NIHMS ID of publication with or without the NIHMS prefix, required
     * @param pmcId PMC ID of publication with or without the PMC prefix, may be empty
     * @param submissionDate Date the manuscript was submitted to NIHMS
     * @param initialApprovalDate Date of initial NIHMS approval
     * @param taggingCompleteDate Date tagging of article was complete
     * @param articleTitle Title of publication, line breaks and repeated spaces in it are replaced by one space
     * @param daysInCurrentStatus Number of days the manuscript has had its current status
     */
    public NihmsPublication(NihmsStatus nihmsStatus, String pmid, String grantNumber, String nihmsId, String pmcId,
                            String submissionDate, String initialApprovalDate, String taggingCompleteDate,
                            String articleTitle, int daysInCurrentStatus) {
        if (nihmsStatus == null) {
            throw new IllegalArgumentException("nihmsStatus cannot be null");
        }
        if (StringUtils.isBlank(nihmsId)) {
            throw new IllegalArgumentException("nihmsId cannot be empty");
        }
        if (StringUtils.isBlank(grantNumber)) {
            throw new IllegalArgumentException("grantNumber cannot be empty");
        }
        this.nihmsStatus = nihmsStatus;
        this.pmid = StringUtils.trimToNull(pmid);
        this.grantNumber = grantNumber.trim();
        this.nihmsId = addPrefix(nihmsId.trim(), NIHMSID_PREFIX);
        this.pmcId = StringUtils.isBlank(pmcId) ? null : addPrefix(pmcId.trim(), PMCID_PREFIX);
        this.submissionDate = StringUtils.trimToNull(submissionDate);
        this.initialApprovalDate = StringUtils.trimToNull(initialApprovalDate);
        this.taggingCompleteDate = StringUtils.trimToNull(taggingCompleteDate);
        this.articleTitle = StringUtils.trimToNull(StringUtils.normalizeSpace(articleTitle));
        this.daysInCurrentStatus = daysInCurrentStatus;
    }

    private static String addPrefix(String id, String prefix) {
        return id.startsWith(prefix) ? id : prefix + id;
    }

    /**
     * @return the pmid, {@code null} if one is not assigned yet
     */
    public String getPmid() {
        return pmid;
    }

    /**
     * @return true if a PMID is assigned
     */
    public boolean hasPmid() {
        return pmid != null;
    }

    /**
     * @return the grantNumber
     */
    public String getGrantNumber() {
        return grantNumber;
    }

    /**
     * @return the NIHMS ID with the NIHMS prefix
     */
    public String getNihmsId() {
        return nihmsId;
    }

    /**
     * @return the NIHMS ID without the NIHMS prefix
     */
    public String getRawNihmsId() {
        return nihmsId.substring(NIHMSID_PREFIX.length());
    }

    /**
     * @return the PMC ID with the PMC prefix, {@code null} if one is not assigned yet
     */
    public String getPmcId() {
        return pmcId;
    }

    /**
     * @return the date the manuscript was submitted to NIHMS
     */
    public String getSubmissionDate() {
        return submissionDate;
    }

    /**
     * @return the initialApprovalDate
     */
    public String getInitialApprovalDate() {
        return initialApprovalDate;
    }

    /**
     * @return the taggingCompleteDate
     */
    public String getTaggingCompleteDate() {
        return taggingCompleteDate;
    }

    /**
     * @return the articleTitle
     */
    public String getArticleTitle() {
        return articleTitle;
    }

    /**
     * @return the nihmsStatus
     */
    public NihmsStatus getNihmsStatus() {
        return nihmsStatus;
    }

    /**
     * @return the number of days the manuscript has had its current status
     */
    public int getDaysInCurrentStatus() {
        return daysInCurrentStatus;
    }

    /**
     * @return true if tagging is complete
     */
    public boolean isTaggingComplete() {
        return taggingCompleteDate != null;
    }

    /**
     * @return true if the manuscript has had its initial approval
     */
    public boolean hasInitialApproval() {
        return initialApprovalDate != null;
    }

    /**
     * @return true if the submitter has started the manuscript in NIHMS and has not finished submitting it
     */
    public boolean isNotSubmitted() {
        return nihmsStatus == NihmsStatus.NOT_SUBMITTED;
    }

    /**
     * NIH does not flag stalled manuscripts in the institutional monitor data. A manuscript is treated as
     * stalled when NIHMS has been waiting on the submitter or reviewer for at least the given number of days.
     *
     * @param stalledDays number of days waiting on a person before a manuscript is considered stalled
     * @return true if the manuscript is stalled
     */
    public boolean isStalled(int stalledDays) {
        return (nihmsStatus == NihmsStatus.AWAITING_USER || nihmsStatus == NihmsStatus.NOT_SUBMITTED)
            && daysInCurrentStatus >= stalledDays;
    }

}
