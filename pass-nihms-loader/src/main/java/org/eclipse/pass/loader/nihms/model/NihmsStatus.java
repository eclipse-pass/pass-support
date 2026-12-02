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

import java.util.Locale;
import java.util.Map;

/**
 * Processing stage of a manuscript in NIHMS, derived from the "current-status" column of the CSV
 * downloaded from the NIHMS institutional monitor.
 *
 * @author Karen Hanson
 */
public enum NihmsStatus {

    /**
     * The manuscript has a PMCID and is available in PMC, or will be once an embargo ends
     */
    COMPLETE,

    /**
     * NIHMS is waiting for the submitter or reviewer to act
     */
    AWAITING_USER,

    /**
     * NIHMS or PMC is processing the manuscript
     */
    IN_PROCESS,

    /**
     * The manuscript was removed from processing and will not reach PMC
     */
    REMOVED;

    private static final Map<String, NihmsStatus> CURRENT_STATUS_MAP = Map.ofEntries(
        Map.entry("available in pmc", COMPLETE),
        Map.entry("under embargo in pmc (pmcid assigned)", COMPLETE),
        Map.entry("submitter's file(s) requested", AWAITING_USER),
        Map.entry("submitter's initial approval or designation of reviewer requested", AWAITING_USER),
        Map.entry("reviewer's initial approval requested", AWAITING_USER),
        Map.entry("reviewer's final approval requested", AWAITING_USER),
        Map.entry("nihms submission review and file preparation", IN_PROCESS),
        Map.entry("nihms conversion to pmc documents", IN_PROCESS),
        Map.entry("nihms review of pmc documents", IN_PROCESS),
        Map.entry("nlm verification of journal information", IN_PROCESS),
        Map.entry("pending final citation data", IN_PROCESS),
        Map.entry("sent to pmc", IN_PROCESS),
        Map.entry("manuscript removed from processing", REMOVED));

    /**
     * Map the text of the "current-status" CSV column to a status.
     *
     * @param currentStatus value of the "current-status" column
     * @return the matching status
     * @throws IllegalArgumentException if the text is not a known NIHMS status
     */
    public static NihmsStatus fromCurrentStatus(String currentStatus) {
        NihmsStatus status = currentStatus == null ? null
            : CURRENT_STATUS_MAP.get(currentStatus.trim().toLowerCase(Locale.ROOT));
        if (status == null) {
            throw new IllegalArgumentException(
                String.format("Unrecognized NIHMS current-status \"%s\"", currentStatus));
        }
        return status;
    }

}
