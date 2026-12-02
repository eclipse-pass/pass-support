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

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * This controls a simple local text file containing a list of complete "nihmsId|grantNumber" combinations
 * that are considered DONE and therefore require no re-processing. Only complete records with a PMCID already
 * assigned should be added to this list. The list is used as a lookup during processing to avoid the excessive
 * database interactions that are required to re-process completed nihms data.
 *
 * @author Karen Hanson
 */
@Component
public class CompletedPublicationsCache {

    private static final String CACHE_FILE_NAME = "complete-cache.data";

    private Set<String> completedPubsCache;
    private final File cacheFile;

    /**
     * @param cacheDirectory directory that holds the cache file, created if it does not exist
     */
    public CompletedPublicationsCache(@Value("${nihmsetl.cache.dir}") String cacheDirectory) {
        completedPubsCache = new HashSet<>();
        cacheFile = new File(cacheDirectory, CACHE_FILE_NAME);
        loadFromFile();
    }

    /**
     * Add nihmsId/awardNumber combination to set
     *
     * @param nihmsId     NIHMS id
     * @param awardNumber award number
     */
    public synchronized void add(String nihmsId, String awardNumber) {
        if (StringUtils.isNotEmpty(nihmsId) && StringUtils.isNotEmpty(awardNumber)
            && !contains(nihmsId, awardNumber)) {
            String cachevalue = nihmsId + "|" + awardNumber;
            try (PrintWriter output = new PrintWriter(new FileWriter(cacheFile, true))) {
                output.println(cachevalue);
                completedPubsCache.add(cachevalue);
            } catch (Exception ex) {
                throw new RuntimeException("Problem writing cachevalue: " + cachevalue + " to cache");
            }
        }
    }

    /**
     * Check if it contains nihmsId/award number combination
     *
     * @param nihmsId     NIHMS id
     * @param awardNumber award number
     * @return true if the id/award number combo is cached
     */
    public synchronized boolean contains(String nihmsId, String awardNumber) {
        if (StringUtils.isNotEmpty(nihmsId) && StringUtils.isNotEmpty(awardNumber)) {
            String cachevalue = nihmsId + "|" + awardNumber;
            return completedPubsCache.contains(cachevalue);
        }
        return false;
    }

    /**
     * Get number of items in cache
     *
     * @return the size of the cache
     */
    public synchronized int size() {
        return completedPubsCache.size();
    }

    /**
     * Empty cache
     */
    public synchronized void clear() {
        try {
            if (cacheFile.exists()) {
                cacheFile.delete();
            }
            completedPubsCache.clear();
        } catch (Exception ex) {
            throw new RuntimeException("Could not clear cache file at path " + cacheFile.getAbsolutePath(), ex);
        }
    }

    /**
     * Load contents of cache file into memory from file
     */
    public synchronized void loadFromFile() {
        try {
            if (!cacheFile.exists()) {
                cacheFile.getParentFile().mkdirs();
                cacheFile.createNewFile();
            }
            // read in cached values
            completedPubsCache = new HashSet<>(Files.readAllLines(cacheFile.toPath()));
        } catch (Exception ex) {
            throw new RuntimeException(
                "Could not create cache file to hold complete records at path " + cacheFile.getAbsolutePath(), ex);
        }
    }

}
