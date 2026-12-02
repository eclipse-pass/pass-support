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

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HTTP client shared by the NIHMS login and the download from the institutional monitor, so that the session
 * cookies set during the login are sent with the download.
 */
@Component
public class NihmsHttpClient {

    // NIH sign-in pages are written for browsers
    private static final String USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0";

    private final InMemoryCookieJar cookieJar = new InMemoryCookieJar();
    private final OkHttpClient client;

    public NihmsHttpClient(@Value("${nihmsetl.http.connect-timeout-ms}") long connectTimeoutMs,
                           @Value("${nihmsetl.http.read-timeout-ms}") long readTimeoutMs) {
        this.client = new OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .cookieJar(cookieJar)
            .addInterceptor(chain -> chain.proceed(
                chain.request().newBuilder().header("User-Agent", USER_AGENT).build()))
            .build();
    }

    /**
     * @return the client, which follows redirects and keeps cookies between requests
     */
    public OkHttpClient client() {
        return client;
    }

    /**
     * Forget the cookies of the current session
     */
    public void clearSession() {
        cookieJar.clear();
    }

}
