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

import java.io.IOException;
import java.nio.file.Path;
import java.util.ConcurrentModificationException;

import org.apache.commons.lang3.StringUtils;
import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Service that takes the path of a CSV downloaded from the NIHMS institutional monitor, and transforms/loads
 * the data into PASS.
 *
 * @author Karen Hanson
 */
@Service
public class NihmsTransformLoadService {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsTransformLoadService.class);

    private final NihmsPublicationToSubmission nihmsPublicationToSubmission;
    private final SubmissionLoader submissionLoader;
    private final CompletedPublicationsCache completedPublicationsCache;

    public NihmsTransformLoadService(SubmissionLoader submissionLoader,
                                     NihmsPublicationToSubmission nihmsPublicationToSubmission,
                                     CompletedPublicationsCache completedPublicationsCache) {
        this.submissionLoader = submissionLoader;
        this.nihmsPublicationToSubmission = nihmsPublicationToSubmission;
        this.completedPublicationsCache = completedPublicationsCache;
    }

    /**
     * Transforms and loads every record in the CSV. A record that fails or does not apply to PASS does not stop
     * the remaining records from being loaded.
     *
     * @param csvPath path of the NIHMS institutional monitor CSV
     * @throws RuntimeException if the file cannot be read or does not have the expected headers
     */
    public void transformAndLoadFile(Path csvPath) {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(csvPath);
        processor.processCsv(pub -> {
            try {
                transformAndLoadNihmsPub(pub);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
        LOG.info("Transform and load complete for {}", csvPath);
    }

    void transformAndLoadNihmsPub(NihmsPublication pub) throws IOException {
        final int MAX_ATTEMPTS = 3; //applies to UpdateConflictExceptions only, which can be recovered from
        int attempt = 0;

        // if the record is complete, let's check the cache to see if it has been processed previously
        if (pub.getNihmsStatus() == NihmsStatus.COMPLETE
            && completedPublicationsCache.contains(pub.getRawNihmsId(), pub.getGrantNumber())) {
            LOG.info("Complete NIHMS record with PMID {}, NIHMS ID {}, and award number {} has been processed " +
                    "in a previous load", pub.getPmid(), pub.getRawNihmsId(), pub.getGrantNumber());
            return;
        }

        while (true) {
            try {
                attempt = attempt + 1;
                SubmissionDTO transformedRecord = nihmsPublicationToSubmission.transform(pub);
                if (transformedRecord.doUpdate()) {
                    submissionLoader.load(transformedRecord);
                } else {
                    LOG.info("No update required for PMID {}, NIHMS ID {}, and award number {}", pub.getPmid(),
                        pub.getRawNihmsId(), pub.getGrantNumber());
                }
                break;
            } catch (NihmsRowSkippedException ex) {
                throw ex;
            } catch (IllegalStateException | ConcurrentModificationException | IllegalArgumentException ex) {
                if (attempt < MAX_ATTEMPTS) {
                    LOG.warn("Update failed for PMID {} and NIHMS ID {} due to database conflict, " +
                            "attempting retry # {}", pub.getPmid(), pub.getRawNihmsId(), attempt);
                    LOG.warn("Error message: {}", ex.getMessage());
                } else {
                    throw new RuntimeException(
                        String.format("Update could not be applied for PMID %s and NIHMS ID %s after %d attempts ",
                            pub.getPmid(), pub.getRawNihmsId(), MAX_ATTEMPTS), ex);
                }
            }
        }

        if (pub.getNihmsStatus() == NihmsStatus.COMPLETE && StringUtils.isNotEmpty(pub.getPmcId())) {
            //add to cache so it doesn't check it again once it has been processed and has a pmcid assigned
            completedPublicationsCache.add(pub.getRawNihmsId(), pub.getGrantNumber());
            LOG.debug("Added NIHMS ID {} and grant \"{}\" to cache", pub.getRawNihmsId(), pub.getGrantNumber());
        }
    }

}
