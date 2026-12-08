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

import static org.eclipse.pass.loader.nihms.load.NihmsPublicationToSubmission.calcRepoCopyStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.eclipse.pass.support.client.model.CopyStatus;
import org.junit.jupiter.api.Test;

/**
 * Tests the logic for calculating the RepositoryCopy copyStatus from the NIHMS data
 *
 * @author Karen Hanson
 */
public class NihmsRepoCopyStatusTest {

    private static final String DATE = "2018-12-11 10:09:08";
    private static final int STALLED_DAYS = 30;

    private static NihmsPublication newTestPub(NihmsStatus status, String initialApprovalDate,
                                               String taggingCompleteDate, int daysInStatus) {
        return new NihmsPublication(status, "123456", "AB 12345", "12345", null, DATE, initialApprovalDate,
                                    taggingCompleteDate, "Title", daysInStatus);
    }

    /**
     * If the NIHMS status is COMPLETE, the RepositoryCopy status is always COMPLETE regardless of what the
     * other columns in the spreadsheet say and independent of the current CopyStatus
     */
    @Test
    public void testCalcCopyStatusComplete() {
        NihmsPublication pub = newTestPub(NihmsStatus.COMPLETE, null, null, 0);
        assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, null, STALLED_DAYS));

        pub = newTestPub(NihmsStatus.COMPLETE, DATE, DATE, 400);
        assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, null, STALLED_DAYS));

        assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, CopyStatus.ACCEPTED, STALLED_DAYS));
        assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, CopyStatus.STALLED, STALLED_DAYS));
        assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, CopyStatus.REJECTED, STALLED_DAYS));
    }

    /**
     * A RepositoryCopy that is COMPLETE in PASS is never moved to another status
     */
    @Test
    public void testCalcCopyStatusNeverLeavesComplete() {
        for (NihmsStatus status : NihmsStatus.values()) {
            NihmsPublication pub = newTestPub(status, DATE, null, 100);
            assertEquals(CopyStatus.COMPLETE, calcRepoCopyStatus(pub, CopyStatus.COMPLETE, STALLED_DAYS));
        }
    }

    /**
     * The RepositoryCopy is accepted when NIHMS has the manuscript and there is no other indication of progress
     */
    @Test
    public void testCalcCopyStatusAccepted() {
        NihmsPublication pub = newTestPub(NihmsStatus.IN_PROCESS, null, null, 5);
        assertEquals(CopyStatus.ACCEPTED, calcRepoCopyStatus(pub, null, STALLED_DAYS));
        assertEquals(CopyStatus.ACCEPTED, calcRepoCopyStatus(pub, CopyStatus.ACCEPTED, STALLED_DAYS));
        //PASS is ahead of NIHMS, roll back to what NIHMS says
        assertEquals(CopyStatus.ACCEPTED, calcRepoCopyStatus(pub, CopyStatus.IN_PROGRESS, STALLED_DAYS));

        //NIHMS is waiting on a person, but not for long enough to be stalled
        pub = newTestPub(NihmsStatus.AWAITING_USER, null, null, STALLED_DAYS - 1);
        assertEquals(CopyStatus.ACCEPTED, calcRepoCopyStatus(pub, null, STALLED_DAYS));
    }

    /**
     * The presence of an initial approval or tagging date indicates in-progress status
     */
    @Test
    public void testCalcCopyStatusInProgress() {
        NihmsPublication pub = newTestPub(NihmsStatus.IN_PROCESS, DATE, null, 5);
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, CopyStatus.ACCEPTED, STALLED_DAYS));

        pub = newTestPub(NihmsStatus.IN_PROCESS, null, DATE, 5);
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, null, STALLED_DAYS));

        pub = newTestPub(NihmsStatus.IN_PROCESS, DATE, DATE, 500);
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, CopyStatus.IN_PROGRESS, STALLED_DAYS));

        //NIHMS is waiting on a person, but not for long enough to be stalled
        pub = newTestPub(NihmsStatus.AWAITING_USER, DATE, DATE, STALLED_DAYS - 1);
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, CopyStatus.ACCEPTED, STALLED_DAYS));

        //a stalled manuscript that the person acted on is in progress again
        pub = newTestPub(NihmsStatus.IN_PROCESS, DATE, DATE, 0);
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, CopyStatus.STALLED, STALLED_DAYS));
    }

    /**
     * The RepositoryCopy is STALLED once NIHMS has waited on the submitter or reviewer for the configured
     * number of days. Time spent in NIHMS processing never stalls it.
     */
    @Test
    public void testCalcCopyStatusStalled() {
        NihmsPublication pub = newTestPub(NihmsStatus.AWAITING_USER, null, null, STALLED_DAYS);
        assertEquals(CopyStatus.STALLED, calcRepoCopyStatus(pub, null, STALLED_DAYS));

        pub = newTestPub(NihmsStatus.AWAITING_USER, DATE, DATE, STALLED_DAYS + 200);
        assertEquals(CopyStatus.STALLED, calcRepoCopyStatus(pub, CopyStatus.IN_PROGRESS, STALLED_DAYS));

        //the threshold is configurable
        assertEquals(CopyStatus.IN_PROGRESS, calcRepoCopyStatus(pub, CopyStatus.IN_PROGRESS, STALLED_DAYS + 201));
    }

    /**
     * A manuscript removed from NIHMS processing is REJECTED
     */
    @Test
    public void testCalcCopyStatusRejected() {
        NihmsPublication pub = newTestPub(NihmsStatus.REMOVED, null, null, 3);
        assertEquals(CopyStatus.REJECTED, calcRepoCopyStatus(pub, null, STALLED_DAYS));
        assertEquals(CopyStatus.REJECTED, calcRepoCopyStatus(pub, CopyStatus.ACCEPTED, STALLED_DAYS));
        assertEquals(CopyStatus.REJECTED, calcRepoCopyStatus(pub, CopyStatus.STALLED, STALLED_DAYS));

        pub = newTestPub(NihmsStatus.REMOVED, DATE, DATE, 300);
        assertEquals(CopyStatus.REJECTED, calcRepoCopyStatus(pub, CopyStatus.IN_PROGRESS, STALLED_DAYS));
    }

}
