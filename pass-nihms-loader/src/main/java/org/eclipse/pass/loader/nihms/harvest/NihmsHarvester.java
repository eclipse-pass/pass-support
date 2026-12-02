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
package org.eclipse.pass.loader.nihms.harvest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Downloads the manuscripts of the institution from the NIHMS institutional monitor as a CSV file.
 */
@Service
public class NihmsHarvester {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsHarvester.class);

    private static final String FILE_NAME_FORMAT = "nihms_monitor_%s_%s_%s.csv";
    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final NihmsLoginService loginService;
    private final NihmsHttpClient httpClient;
    private final String apiUrl;
    private final String refererUrl;
    private final Path downloadDirectory;

    public NihmsHarvester(NihmsLoginService loginService,
                          NihmsHttpClient httpClient,
                          @Value("${nihmsetl.api.url}") String apiUrl,
                          @Value("${nihmsetl.api.referer}") String refererUrl,
                          @Value("${nihmsetl.data.dir}") String downloadDirectory) {
        this.loginService = loginService;
        this.httpClient = httpClient;
        this.apiUrl = apiUrl;
        this.refererUrl = refererUrl;
        this.downloadDirectory = Path.of(downloadDirectory);
    }

    /**
     * Log in to NIHMS and download the manuscripts with activity in the last months. The period is downloaded in
     * batches, one CSV file for each, so that a long period does not become one large request.
     *
     * @param months      number of months of activity to download, counting back from today
     * @param batchMonths the most months of activity to download in one request
     * @return the paths of the CSV files, the batch with the oldest activity first
     * @throws IOException if the login or a download fails
     */
    public List<Path> harvest(int months, int batchMonths) throws IOException {
        List<DateRange> batches = batches(LocalDate.now(ZoneId.systemDefault()), months, batchMonths);
        loginService.login();

        List<Path> files = new ArrayList<>();
        for (DateRange batch : batches) {
            LOG.info("Downloading batch {} of {}", files.size() + 1, batches.size());
            files.add(download(batch.activityAfter(), batch.activityBefore()));
        }
        return files;
    }

    /**
     * Log in to NIHMS and download the manuscripts with activity in a date range.
     *
     * @param activityAfter  start of the date range
     * @param activityBefore end of the date range
     * @return the path of the CSV file
     * @throws IOException if the login or download fails
     */
    public Path harvest(LocalDate activityAfter, LocalDate activityBefore) throws IOException {
        loginService.login();
        return download(activityAfter, activityBefore);
    }

    /**
     * Divide the months before a day into date ranges of at most {@code batchMonths} months. The end of a range
     * is the start of the next, so no day is left out however NIHMS treats the boundaries. A manuscript that is
     * downloaded in two batches has the same data in both.
     *
     * @param today       the day to count back from
     * @param months      number of months to cover
     * @param batchMonths the most months in one range
     * @return the date ranges, oldest first
     */
    static List<DateRange> batches(LocalDate today, int months, int batchMonths) {
        if (months < 1 || batchMonths < 1) {
            throw new IllegalArgumentException("The months to harvest and the months in a batch must be at least 1");
        }
        LocalDate start = today.minusMonths(months);
        // the last range ends tomorrow so that today's activity is included however NIHMS treats the boundary
        LocalDate end = today.plusDays(1);

        List<DateRange> batches = new ArrayList<>();
        for (int covered = 0; covered < months; covered += batchMonths) {
            boolean last = covered + batchMonths >= months;
            batches.add(new DateRange(start.plusMonths(covered), last ? end : start.plusMonths(covered + batchMonths)));
        }
        return batches;
    }

    private Path download(LocalDate activityAfter, LocalDate activityBefore) throws IOException {
        HttpUrl url = HttpUrl.get(apiUrl).newBuilder()
            .addQueryParameter("format", "csv")
            .addQueryParameter("activity_after", activityAfter.toString())
            .addQueryParameter("activity_before", activityBefore.toString())
            .build();
        Request request = new Request.Builder().url(url).header("Referer", refererUrl).build();

        LOG.info("Downloading NIHMS institutional monitor data with activity from {} to {}", activityAfter,
            activityBefore);
        Files.createDirectories(downloadDirectory);
        Path csv = downloadDirectory.resolve(String.format(FILE_NAME_FORMAT, activityAfter, activityBefore,
            LocalDateTime.now(ZoneId.systemDefault()).format(FILE_TIMESTAMP)));

        try (Response response = httpClient.client().newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException(String.format(
                    "Download from the NIHMS institutional monitor failed with HTTP status %d. Status 403 means "
                    + "the account is not logged in or does not have access to the institutional monitor.",
                    response.code()));
            }
            String contentType = response.header("Content-Type", "");
            if (!contentType.contains("csv")) {
                throw new IOException("Download from the NIHMS institutional monitor was not a CSV, content type "
                    + "was \"" + contentType + "\"");
            }
            try (InputStream body = response.body().byteStream()) {
                Files.copy(body, csv, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        LOG.info("Saved NIHMS institutional monitor data to {}", csv);
        return csv;
    }

    /**
     * Activity dates of one download.
     *
     * @param activityAfter  start of the date range
     * @param activityBefore end of the date range
     */
    record DateRange(LocalDate activityAfter, LocalDate activityBefore) {
    }

}
