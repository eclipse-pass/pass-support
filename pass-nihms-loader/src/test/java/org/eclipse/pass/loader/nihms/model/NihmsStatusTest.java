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
package org.eclipse.pass.loader.nihms.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Tests the mapping of the current-status column of the NIHMS institutional monitor CSV
 */
public class NihmsStatusTest {

    @Test
    public void testFromCurrentStatus() {
        Map<String, NihmsStatus> expected = Map.ofEntries(
            Map.entry("Available in PMC", NihmsStatus.COMPLETE),
            Map.entry("Under embargo in PMC (PMCID Assigned)", NihmsStatus.COMPLETE),
            Map.entry("Submitter's File(s) Requested", NihmsStatus.NOT_SUBMITTED),
            Map.entry("Submitter's Initial Approval or Designation of Reviewer Requested",
                NihmsStatus.NOT_SUBMITTED),
            Map.entry("Reviewer's Initial Approval Requested", NihmsStatus.AWAITING_USER),
            Map.entry("Reviewer's Final Approval Requested", NihmsStatus.AWAITING_USER),
            Map.entry("Submitter's Action Requested Prior to File Upload", NihmsStatus.NOT_SUBMITTED),
            Map.entry("Submitter's Action Requested Following Reviewer's Rejection of Initial Submission",
                NihmsStatus.AWAITING_USER),
            Map.entry("Reviewer's Approval of the Submission Statement Requested", NihmsStatus.AWAITING_USER),
            Map.entry("Reviewer's File(s) Requested", NihmsStatus.AWAITING_USER),
            Map.entry("NIHMS Submission Review and File Preparation", NihmsStatus.IN_PROCESS),
            Map.entry("NIHMS Conversion to PMC Documents", NihmsStatus.IN_PROCESS),
            Map.entry("NIHMS Review of PMC Documents", NihmsStatus.IN_PROCESS),
            Map.entry("NIHMS Revision of PMC Documents Following Reviewer's Rejection", NihmsStatus.IN_PROCESS),
            Map.entry("NLM Verification of Journal Information", NihmsStatus.IN_PROCESS),
            Map.entry("Pending Final Citation Data", NihmsStatus.IN_PROCESS),
            Map.entry("Sent to PMC", NihmsStatus.IN_PROCESS),
            Map.entry("Manuscript Removed from Processing", NihmsStatus.REMOVED),
            Map.entry("  available in pmc ", NihmsStatus.COMPLETE));

        expected.forEach((currentStatus, status) ->
            assertEquals(status, NihmsStatus.fromCurrentStatus(currentStatus), currentStatus));
    }

    @Test
    public void testUnknownCurrentStatus() {
        for (String currentStatus : Arrays.asList(null, "", "compliant", "Lost in the Mail", "Withdrawn from PMC")) {
            assertThrows(IllegalArgumentException.class, () -> NihmsStatus.fromCurrentStatus(currentStatus));
        }
    }

    /**
     * A manuscript without a status or withdrawn from PMC is not loaded. A status that is not known is not one of
     * these, so that it is reported as a failure.
     */
    @Test
    public void testIsNotLoaded() {
        for (String currentStatus : Arrays.asList(null, "", "  ", "Withdrawn from PMC", " withdrawn from pmc ")) {
            assertTrue(NihmsStatus.isNotLoaded(currentStatus), currentStatus);
        }
        for (String currentStatus : Arrays.asList("Available in PMC", "Manuscript Removed from Processing",
                                                  "Lost in the Mail")) {
            assertFalse(NihmsStatus.isNotLoaded(currentStatus), currentStatus);
        }
    }

}
