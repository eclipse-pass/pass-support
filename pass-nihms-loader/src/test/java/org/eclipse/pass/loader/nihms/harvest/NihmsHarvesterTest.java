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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the NIHMS login and the download from the institutional monitor against two mock servers, one standing
 * in for NIHMS and one for the NCBI and NIH sign-in services. The mock servers reproduce the kinds of hand-off
 * that the real services use: redirects, forms that a browser submits automatically, and the NIH Login form
 * whose action is set by JavaScript.
 */
public class NihmsHarvesterTest {

    private static final String USER = "test-era-user";
    private static final String PASSWORD = "test-era-pass word&1";
    private static final String SESSION_COOKIE = "NIHMS_ID_SESSION=test-session";
    private static final String CSV = "NIHMSID,PMID\n123,456\n";

    private static final String LOGIN_FORM =
        "<html><head><title>Sign In - NIH Login</title></head><body>"
        + "<form method=\"get\" action=\"/other\"><input type=\"hidden\" name=\"piv\" value=\"1\"></form>"
        + "<form AUTOCOMPLETE = \"off\" method=\"post\" name=\"CredSelectorNotice\" id=\"CredSelectorNotice\">"
        + "<input type=\"hidden\" name=\"TARGET\" value=\"-SM-target\"/>"
        + "<input type=\"text\" id=\"USER\" name=\"USER\" required>"
        + "<input name=\"PASSWORD\" id=\"PASSWORD\" type=\"password\" required>"
        + "<button type=\"submit\" onclick=\"return submitForm(1);\">Log in</button>"
        + "</form></body></html>";

    @RegisterExtension
    static WireMockExtension nihms = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @RegisterExtension
    static WireMockExtension signIn = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @TempDir
    Path dataDir;

    private String nihmsUrl;
    private String signInUrl;

    @BeforeEach
    public void stubServers() {
        // the login is complete when the client is back on the NIHMS host, so the hosts must differ
        nihmsUrl = "http://localhost:" + nihms.getPort();
        signInUrl = "http://127.0.0.1:" + signIn.getPort();

        nihms.stubFor(get(urlEqualTo("/login/")).willReturn(html(
            "<html><body><script id=\"login-urls\" type=\"application/json\">"
            + "{\"nih\": \"/favorite/?id=nih\", \"era\": \"/favorite/?id=era\\u0026url=signin\"}"
            + "</script></body></html>")));
        nihms.stubFor(get(urlEqualTo("/favorite/?id=era&url=signin")).willReturn(redirect(signInUrl + "/signin")));
        nihms.stubFor(get(urlEqualTo("/id/login/?auth_id=era")).willReturn(
            redirect("/").withHeader("Set-Cookie", SESSION_COOKIE + "; Path=/")));
        nihms.stubFor(get(urlEqualTo("/")).willReturn(html("<html><body>NIHMS</body></html>")));

        nihms.stubFor(get(urlPathEqualTo("/api/institution/manuscript/"))
            .willReturn(aResponse().withStatus(403).withHeader("Content-Type", "text/csv").withBody("denied")));
        nihms.stubFor(get(urlPathEqualTo("/api/institution/manuscript/"))
            .withHeader("Cookie", containing(SESSION_COOKIE))
            .willReturn(aResponse().withHeader("Content-Type", "text/csv; charset=utf-8").withBody(CSV)));

        // a page that a browser submits with JavaScript
        signIn.stubFor(get(urlEqualTo("/signin")).willReturn(html(
            "<html><body onload=\"document.target.submit()\">"
            + "<form name=\"target\" action=\"" + signInUrl + "/federation\" method=\"get\">"
            + "<input type=\"hidden\" name=\"accounttype\" value=\"commons\">"
            + "</form></body></html>")));
        signIn.stubFor(get(urlEqualTo("/federation?accounttype=commons")).willReturn(redirect("/forms/login.aspx")));
        signIn.stubFor(get(urlEqualTo("/forms/login.aspx")).willReturn(html(LOGIN_FORM)));

        // wrong credentials show the form again
        signIn.stubFor(post(urlEqualTo("/siteminderagent/forms/login.fcc")).willReturn(html(LOGIN_FORM)));
        signIn.stubFor(post(urlEqualTo("/siteminderagent/forms/login.fcc"))
            .withFormParam("USER", equalTo(USER))
            .withFormParam("PASSWORD", equalTo(PASSWORD))
            .withFormParam("TARGET", equalTo("-SM-target"))
            .willReturn(html(
                "<html><body onload=\"document.forms[0].submit()\">"
                + "<form action=\"/saml\" method=\"POST\">"
                + "<input type=\"hidden\" name=\"SAMLResponse\" value=\"abc+/=\">"
                + "<noscript><input type=\"submit\" value=\"Continue\"></noscript>"
                + "</form></body></html>")));
        signIn.stubFor(post(urlEqualTo("/saml"))
            .withFormParam("SAMLResponse", equalTo("abc+/="))
            .willReturn(redirect("/signedin")));

        // a page that a browser leaves with JavaScript, as the NCBI sign-in does after a successful login
        signIn.stubFor(get(urlEqualTo("/signedin")).willReturn(html(
            "<html><head><script type=\"text/javascript\"><!--\n"
            + "function rdr() {\nwindow.location.replace(\"" + signInUrl + "/logincheck?back=1\");\n}\n"
            + "// -->\n</script></head><body onload=\"javascript:rdr();\">"
            + "<noscript>Click <a href='" + signInUrl + "/logincheck?back=1'>here</a> to continue.</noscript>"
            + "</body></html>")));
        signIn.stubFor(get(urlEqualTo("/logincheck?back=1"))
            .willReturn(redirect(nihmsUrl + "/id/login/?auth_id=era")));
    }

    @Test
    public void testLoginAndDownload() throws IOException {
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        Path csv = harvester.harvest(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 2));

        assertEquals(CSV, Files.readString(csv));
        assertEquals(dataDir, csv.getParent());
        assertTrue(csv.getFileName().toString().matches("nihms_monitor_2026-11-01_2026-12-02_\\d{14}\\.csv"));

        nihms.verify(getRequestedFor(urlEqualTo(
            "/api/institution/manuscript/?format=csv&activity_after=2026-11-01&activity_before=2026-12-02"))
            .withHeader("Referer", equalTo(nihmsUrl + "/institution/")));
        signIn.verify(1, postRequestedFor(urlEqualTo("/siteminderagent/forms/login.fcc")));
        // the form on the NIH Login page that is not the sign-in form is never submitted
        signIn.verify(0, getRequestedFor(urlPathEqualTo("/other")));
    }

    @Test
    public void testLoginFollowsLocationSetByScript() throws IOException {
        signIn.stubFor(get(urlEqualTo("/signedin")).willReturn(html(
            "<html><head><script>window.location.href = '/logincheck?back=1';</script></head>"
            + "<body></body></html>")));

        Path csv = newHarvester(USER, PASSWORD).harvest(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1));

        assertEquals(CSV, Files.readString(csv));
        signIn.verify(getRequestedFor(urlEqualTo("/logincheck?back=1")));
    }

    @Test
    public void testHarvestInBatches() throws IOException {
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);
        LocalDate today = LocalDate.now();

        List<Path> files = harvester.harvest(3, 2);

        assertEquals(2, files.size());
        assertEquals(2, files.stream().distinct().count());
        for (Path file : files) {
            assertEquals(CSV, Files.readString(file));
        }
        // the batch with the oldest activity is first
        assertTrue(files.get(0).getFileName().toString().startsWith("nihms_monitor_" + today.minusMonths(3) + "_"));

        nihms.verify(getRequestedFor(urlPathEqualTo("/api/institution/manuscript/"))
            .withQueryParam("format", equalTo("csv"))
            .withQueryParam("activity_after", equalTo(today.minusMonths(3).toString()))
            .withQueryParam("activity_before", equalTo(today.minusMonths(3).plusMonths(2).toString())));
        nihms.verify(getRequestedFor(urlPathEqualTo("/api/institution/manuscript/"))
            .withQueryParam("activity_after", equalTo(today.minusMonths(3).plusMonths(2).toString()))
            .withQueryParam("activity_before", equalTo(today.plusDays(1).toString())));
        // one login for all of the batches
        signIn.verify(1, postRequestedFor(urlEqualTo("/siteminderagent/forms/login.fcc")));
    }

    @Test
    public void testBatches() {
        LocalDate today = LocalDate.of(2026, 12, 2);

        assertEquals(List.of(new NihmsHarvester.DateRange(LocalDate.of(2026, 9, 2), LocalDate.of(2026, 11, 2)),
                             new NihmsHarvester.DateRange(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 3))),
            NihmsHarvester.batches(today, 3, 2));
        assertEquals(List.of(new NihmsHarvester.DateRange(LocalDate.of(2026, 8, 2), LocalDate.of(2026, 10, 2)),
                             new NihmsHarvester.DateRange(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 12, 3))),
            NihmsHarvester.batches(today, 4, 2));
        // a batch size larger than the period is one batch
        assertEquals(List.of(new NihmsHarvester.DateRange(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 3))),
            NihmsHarvester.batches(today, 1, 2));
        assertEquals(3, NihmsHarvester.batches(today, 3, 1).size());

        assertThrows(IllegalArgumentException.class, () -> NihmsHarvester.batches(today, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> NihmsHarvester.batches(today, 3, 0));
    }

    @Test
    public void testEachHarvestStartsNewSession() throws IOException {
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        harvester.harvest(1, 2);
        harvester.harvest(1, 2);

        signIn.verify(2, postRequestedFor(urlEqualTo("/siteminderagent/forms/login.fcc")));
        nihms.verify(2, getRequestedFor(urlEqualTo("/login/")).withHeader("Cookie", absent()));
    }

    @Test
    public void testWrongPassword() {
        NihmsHarvester harvester = newHarvester(USER, "wrong");

        NihmsLoginException ex = assertThrows(NihmsLoginException.class, () -> harvester.harvest(1, 2));

        assertTrue(ex.getMessage().contains("not accepted"));
        assertFalse(ex.getMessage().contains("wrong"));
        signIn.verify(1, postRequestedFor(urlEqualTo("/siteminderagent/forms/login.fcc")));
        nihms.verify(0, getRequestedFor(urlPathEqualTo("/api/institution/manuscript/")));
        assertEquals(0, dataDir.toFile().list().length);
    }

    @Test
    public void testMissingCredentials() {
        NihmsHarvester harvester = newHarvester(USER, " ");

        assertThrows(NihmsLoginException.class, () -> harvester.harvest(1, 2));

        nihms.verify(0, getRequestedFor(urlEqualTo("/login/")));
    }

    @Test
    public void testPageThatCannotBeAnswered() {
        // for example a request for a second factor
        signIn.stubFor(post(urlEqualTo("/siteminderagent/forms/login.fcc")).willReturn(html(
            "<html><head><title>Enter your one-time code</title></head><body><div>code</div></body></html>")));
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        NihmsLoginException ex = assertThrows(NihmsLoginException.class, () -> harvester.harvest(1, 2));

        assertTrue(ex.getMessage().contains("Enter your one-time code"));
        nihms.verify(0, getRequestedFor(urlPathEqualTo("/api/institution/manuscript/")));
    }

    @Test
    public void testSignInServiceError() {
        signIn.stubFor(get(urlEqualTo("/forms/login.aspx")).willReturn(aResponse().withStatus(503)));
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        NihmsLoginException ex = assertThrows(NihmsLoginException.class, () -> harvester.harvest(1, 2));

        assertTrue(ex.getMessage().contains("503"));
    }

    @Test
    public void testLoginEndsOnNihmsLoginPage() {
        nihms.stubFor(get(urlEqualTo("/id/login/?auth_id=era")).willReturn(redirect("/login/")));
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        assertThrows(NihmsLoginException.class, () -> harvester.harvest(1, 2));

        nihms.verify(0, getRequestedFor(urlPathEqualTo("/api/institution/manuscript/")));
    }

    @Test
    public void testAccountWithoutAccessToMonitor() {
        nihms.stubFor(get(urlEqualTo("/id/login/?auth_id=era")).willReturn(
            redirect("/").withHeader("Set-Cookie", "NIHMS_ID_SESSION=no-access; Path=/")));
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        IOException ex = assertThrows(IOException.class, () -> harvester.harvest(1, 2));

        assertTrue(ex.getMessage().contains("403"));
        assertEquals(0, dataDir.toFile().list().length);
    }

    @Test
    public void testDownloadIsNotCsv() {
        nihms.stubFor(get(urlPathEqualTo("/api/institution/manuscript/"))
            .withHeader("Cookie", containing(SESSION_COOKIE))
            .willReturn(html("<html><body>Maintenance</body></html>")));
        NihmsHarvester harvester = newHarvester(USER, PASSWORD);

        assertThrows(IOException.class, () -> harvester.harvest(1, 2));

        assertEquals(0, dataDir.toFile().list().length);
    }

    private NihmsHarvester newHarvester(String user, String password) {
        NihmsHttpClient httpClient = new NihmsHttpClient(5000, 5000);
        NihmsLoginService loginService = new NihmsLoginService(httpClient, nihmsUrl + "/login/",
            "/siteminderagent/forms/login.fcc", user, password);
        return new NihmsHarvester(loginService, httpClient, nihmsUrl + "/api/institution/manuscript/",
            nihmsUrl + "/institution/", dataDir.toString());
    }

    private static ResponseDefinitionBuilder html(String body) {
        return aResponse().withHeader("Content-Type", "text/html; charset=ISO-8859-1").withBody(body);
    }

    private static ResponseDefinitionBuilder redirect(String location) {
        return aResponse().withStatus(302).withHeader("Location", location);
    }

}
