/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.melcloud.internal.home.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.melcloud.internal.exceptions.MelCloudCommException;
import org.openhab.binding.melcloud.internal.home.api.dto.MelCloudHomeAtaControlRequest;
import org.openhab.binding.melcloud.internal.home.api.dto.MelCloudHomeAtwScheduleWriteRequest;
import org.openhab.binding.melcloud.internal.home.api.dto.MelCloudHomeUserContext;

/**
 * Unit tests for {@link MelCloudHomeApiClient}. Jetty's {@link HttpClient} is mocked, so the wire-level contract can be
 * verified without any real network access.
 *
 * <p>
 * {@code @SuppressWarnings("null")}: Mockito's {@code ArgumentCaptor}/{@code ArgumentMatchers} are not designed with
 * null type annotations in mind, so combining them with this {@code @NonNullByDefault} test class produces
 * "unsafe interpretation" compiler advisories with no null-safety benefit.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class MelCloudHomeApiClientTest {

    private static final String ACCESS_TOKEN = "test-access-token";
    private static final String UNIT_ID = "unit-1";

    private final HttpClient httpClient = mock(HttpClient.class);
    private final Request httpRequest = mock(Request.class, RETURNS_SELF);
    private final MelCloudHomeApiClient client = new MelCloudHomeApiClient(httpClient);

    @BeforeEach
    void setUp() {
        when(httpClient.newRequest(anyString())).thenReturn(httpRequest);
    }

    @Test
    void whenContextResponseIsValidThenFetchUserContextParsesIt() throws MelCloudCommException {
        // Arrange
        String json = "{\"buildings\":[{\"id\":\"b1\",\"name\":\"Home\",\"airToAirUnits\":[{\"id\":\"" + UNIT_ID
                + "\",\"givenDisplayName\":\"Living Room\"}],\"airToWaterUnits\":[]}],\"guestBuildings\":[]}";
        mockGetResponse(json);

        // Act
        MelCloudHomeUserContext context = client.fetchUserContext(ACCESS_TOKEN);

        // Assert
        assertEquals(1, context.getAllAtaUnits().size());
        assertEquals(UNIT_ID, context.getAllAtaUnits().get(0).id);
    }

    @Test
    void whenContextResponseIsEmptyBodyThenFetchUserContextThrows() {
        // Arrange
        mockGetResponse("");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenContextResponseIsMalformedJsonThenFetchUserContextThrows() {
        // Arrange
        mockGetResponse("{not-json");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenServerReturnsClientErrorThenFetchUserContextThrowsCommException() {
        // Arrange
        mockGetError(new IOException("Server returned HTTP response code: 401 for URL"));

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenServerReturnsServerErrorThenFetchUserContextThrowsCommException() {
        // Arrange
        mockGetError(new IOException("Server returned HTTP response code: 500 for URL"));

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenConnectionTimesOutThenFetchUserContextThrowsCommException() {
        // Arrange
        mockGetError(new IOException("Read timed out"));

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenEnergyTelemetryResponseIsEmptyThenFetchLatestEnergyKwhReturnsEmpty() throws MelCloudCommException {
        // Arrange
        mockGetResponse("");

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, Instant.EPOCH, Instant.now(),
                MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED);

        // Assert
        assertTrue(latest.isEmpty());
    }

    @Test
    void whenAtaCumulativeEnergyIsFetchedThenWattHoursAreConvertedToKwh() throws MelCloudCommException {
        // Arrange: the ATA cumulative measure reports Wh on the wire
        mockGetResponse(energyResponse("cumulative_energy_consumed_since_last_upload", currentHour(), "1500.0"));
        Instant now = Instant.now();

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.truncatedTo(ChronoUnit.HOURS),
                now, MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED);

        // Assert
        assertEquals(Optional.of(1.5), latest);
    }

    @Test
    void whenAtwIntervalEnergyIsFetchedThenKilowattHoursArePassedThrough() throws MelCloudCommException {
        // Arrange: the ATW interval measures report kWh per bucket on the wire
        mockGetResponse(energyResponse("interval_energy_consumed", currentHour(), "1.5"));
        Instant now = Instant.now();

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.truncatedTo(ChronoUnit.HOURS),
                now, MelCloudHomeApiClient.MEASURE_ATW_INTERVAL_ENERGY_CONSUMED);

        // Assert
        assertEquals(Optional.of(1.5), latest);
    }

    @Test
    void whenTheLatestBucketBelongsToAPreviousHourThenFetchLatestEnergyKwhReturnsEmpty() throws MelCloudCommException {
        // Arrange: the endpoint omits hours without data, so the newest bucket of the window can be older than the
        // interval the channels advertise; publishing it would present stale energy as the latest reading.
        Instant now = Instant.now();
        mockGetResponse(energyResponse("interval_energy_consumed", previousHour(), "4.5"));

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.truncatedTo(ChronoUnit.HOURS),
                now, MelCloudHomeApiClient.MEASURE_ATW_INTERVAL_ENERGY_CONSUMED);

        // Assert
        assertTrue(latest.isEmpty());
    }

    @Test
    void whenTheBucketOfAPreviousHourHasSecondsThenFetchLatestEnergyKwhReturnsEmpty() throws MelCloudCommException {
        // Arrange: the format the endpoint really uses
        mockGetResponse(energyResponse("interval_energy_consumed", previousHour() + ":00.000000000", "0.8"));
        Instant now = Instant.now();

        // Act & Assert
        assertTrue(client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.minus(2, ChronoUnit.HOURS), now,
                MelCloudHomeApiClient.MEASURE_ATW_INTERVAL_ENERGY_CONSUMED).isEmpty());
    }

    @Test
    void whenTheEnergyOfAnHourIsFetchedThenOnlyTheBucketOfThatHourIsUsed() throws MelCloudCommException {
        // Arrange
        mockGetResponse("{\"measureData\":[{\"type\":\"cumulativeEnergyConsumedSinceLastUpload\",\"values\":["
                + "{\"time\":\"2027-01-02 06:00:00.000000000\",\"value\":\"1000.0\"},"
                + "{\"time\":\"2027-01-02 07:00:00.000000000\",\"value\":\"900.0\"},"
                + "{\"time\":\"2027-01-02 08:00:00.000000000\",\"value\":\"600.0\"}]}]}");

        // Act & Assert
        assertEquals(Optional.of(0.9), client.fetchEnergyKwhOfHour(ACCESS_TOKEN, UNIT_ID,
                Instant.parse("2027-01-02T07:00:00Z"), MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED));
        assertEquals(Optional.empty(), client.fetchEnergyKwhOfHour(ACCESS_TOKEN, UNIT_ID,
                Instant.parse("2027-01-02T05:00:00Z"), MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED));
    }

    @Test
    void whenTheEnergyOfTheCurrentHourIsFetchedAgainThenTheWindowStartsAtAnotherMinuteBeforeTheHour()
            throws MelCloudCommException {
        // Arrange: the server caches its answer by the start of the window, and truncates the hour the window starts in
        mockGetResponse("{\"measureData\":[{\"type\":\"cumulativeEnergyConsumedSinceLastUpload\",\"values\":["
                + "{\"time\":\"2027-01-02 07:00:00.000000000\",\"value\":\"200.0\"},"
                + "{\"time\":\"2027-01-02 08:00:00.000000000\",\"value\":\"1000.0\"}]}]}");
        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);

        // Act
        Optional<Double> first = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID,
                Instant.parse("2027-01-02T08:00:00Z"), Instant.parse("2027-01-02T08:00:30Z"),
                MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED);
        Optional<Double> second = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID,
                Instant.parse("2027-01-02T08:00:00Z"), Instant.parse("2027-01-02T08:59:30Z"),
                MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED);

        // Assert
        verify(httpClient, times(2)).newRequest(urlCaptor.capture());
        assertTrue(urlCaptor.getAllValues().get(0).contains("from=2027-01-02+07%3A59&"));
        assertTrue(urlCaptor.getAllValues().get(1).contains("from=2027-01-02+07%3A00&"));
        assertEquals(Optional.of(1.0), first);
        assertEquals(Optional.of(1.0), second);
    }

    @Test
    void whenTheEnergyOfAnHourIsFetchedThenTheWindowStartsBeforeThatHour() throws MelCloudCommException {
        // Arrange
        mockGetResponse("");
        Instant hourStart = Instant.parse("2027-01-02T07:00:00Z");

        // Act
        client.fetchEnergyKwhOfHour(ACCESS_TOKEN, UNIT_ID, hourStart,
                MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED);

        // Assert
        assertTrue(requestedUrl().contains("from=2027-01-02+06%3A"));
    }

    @Test
    void whenTheBucketTimestampCannotBeParsedThenTheValueIsStillReturned() throws MelCloudCommException {
        // Arrange: a wire format change must not silently drop energy data
        mockGetResponse(energyResponse("interval_energy_consumed", "not-a-timestamp", "1.5"));
        Instant now = Instant.now();

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.truncatedTo(ChronoUnit.HOURS),
                now, MelCloudHomeApiClient.MEASURE_ATW_INTERVAL_ENERGY_CONSUMED);

        // Assert
        assertEquals(Optional.of(1.5), latest);
    }

    @Test
    void whenTheBucketValueIsNotNumericThenFetchLatestEnergyKwhReturnsEmpty() throws MelCloudCommException {
        // Arrange
        mockGetResponse(energyResponse("interval_energy_consumed", currentHour(), "not-a-number"));
        Instant now = Instant.now();

        // Act
        Optional<Double> latest = client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, now.truncatedTo(ChronoUnit.HOURS),
                now, MelCloudHomeApiClient.MEASURE_ATW_INTERVAL_ENERGY_CONSUMED);

        // Assert
        assertTrue(latest.isEmpty());
    }

    @Test
    void whenAnUnknownEnergyMeasureIsFetchedThenFetchLatestEnergyKwhThrows() {
        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID,
                Instant.EPOCH, Instant.now(), "unknown_measure"));
    }

    @Test
    void whenRssiTelemetryIsAvailableThenFetchLatestRssiReturnsTheLatestSample() throws MelCloudCommException {
        // Arrange
        mockGetResponse(energyResponse("rssi", currentHour(), "-65.0"));

        // Act & Assert
        assertEquals(Optional.of(-65), client.fetchLatestRssi(ACCESS_TOKEN, UNIT_ID, Instant.EPOCH, Instant.now()));
    }

    @Test
    void whenNoRssiTelemetryIsAvailableThenFetchLatestRssiReturnsEmpty() throws MelCloudCommException {
        // Arrange
        mockGetResponse("");

        // Act & Assert
        assertTrue(client.fetchLatestRssi(ACCESS_TOKEN, UNIT_ID, Instant.EPOCH, Instant.now()).isEmpty());
    }

    private static String energyResponse(String measure, String time, String value) {
        return "{\"measureData\":[{\"type\":\"" + measure + "\",\"values\":[{\"time\":\"" + time + "\",\"value\":\""
                + value + "\"}]}]}";
    }

    private static String currentHour() {
        return bucketTime(Instant.now().truncatedTo(ChronoUnit.HOURS));
    }

    private static String previousHour() {
        return bucketTime(Instant.now().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS));
    }

    private static String bucketTime(Instant instant) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC).format(instant);
    }

    @Test
    void whenControlAtaUnitIsCalledThenUnsetFieldsAreSerializedAsExplicitNulls()
            throws MelCloudCommException, IOException {
        // Arrange
        mockResponse(200, "");

        MelCloudHomeAtaControlRequest request = new MelCloudHomeAtaControlRequest();
        request.power = true;

        // Act
        client.controlAtaUnit(ACCESS_TOKEN, UNIT_ID, request);

        // Assert
        verify(httpRequest).method(HttpMethod.PUT);
        String body = sentBody();
        assertTrue(body.contains("\"power\":true"));
        assertTrue(body.contains("\"operationMode\":null"));
    }

    @Test
    void whenCreateOrUpdateAtwScheduleIsCalledThenPostIsSentToTheScheduleUrl()
            throws MelCloudCommException, IOException {
        // Arrange: provisional endpoint/shape — this only verifies the client sends what it's told to,
        // not that the server actually accepts it.
        mockResponse(200, "");

        MelCloudHomeAtwScheduleWriteRequest request = new MelCloudHomeAtwScheduleWriteRequest();
        request.id = "schedule-1";
        request.power = true;

        // Act
        client.createOrUpdateAtwSchedule(ACCESS_TOKEN, UNIT_ID, request);

        // Assert
        verify(httpRequest).method(HttpMethod.POST);
        assertTrue(requestedUrl().endsWith("/monitor/atwcloudschedule/" + UNIT_ID));
        String body = sentBody();
        assertTrue(body.contains("\"id\":\"schedule-1\""));
        assertTrue(body.contains("\"power\":true"));
    }

    @Test
    void whenDeleteAtwScheduleIsCalledThenDeleteIsSentToTheEntryUrl() throws MelCloudCommException {
        // Arrange
        mockResponse(200, "");

        // Act
        client.deleteAtwSchedule(ACCESS_TOKEN, UNIT_ID, "schedule-1");

        // Assert
        verify(httpRequest).method(HttpMethod.DELETE);
        assertTrue(requestedUrl().endsWith("/monitor/atwcloudschedule/" + UNIT_ID + "/schedule-1"));
    }

    @Test
    void whenSetAtwScheduleEnabledIsCalledThenPutIsSentWithEnabledBody() throws MelCloudCommException, IOException {
        // Arrange
        mockResponse(200, "");

        // Act
        client.setAtwScheduleEnabled(ACCESS_TOKEN, UNIT_ID, false);

        // Assert
        verify(httpRequest).method(HttpMethod.PUT);
        assertTrue(requestedUrl().endsWith("/monitor/atwcloudschedule/" + UNIT_ID + "/enabled"));
        String body = sentBody();
        assertTrue(body.contains("\"enabled\":false"));
    }

    @Test
    void whenWebSocketHashResponseIsValidThenFetchWebSocketHashReturnsHash() throws MelCloudCommException {
        // Arrange
        mockGetResponse("{\"hash\":\"abc123\",\"userId\":\"u1\"}");

        // Act
        String hash = client.fetchWebSocketHash(ACCESS_TOKEN);

        // Assert
        assertEquals("abc123", hash);
    }

    @Test
    void whenWebSocketHashResponseIsEmptyBodyThenFetchWebSocketHashThrows() {
        // Arrange
        mockGetResponse("");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchWebSocketHash(ACCESS_TOKEN));
    }

    @Test
    void whenWebSocketHashResponseIsMalformedJsonThenFetchWebSocketHashThrows() {
        // Arrange
        mockGetResponse("{not-json");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchWebSocketHash(ACCESS_TOKEN));
    }

    @Test
    void whenWebSocketHashResponseIsMissingHashFieldThenFetchWebSocketHashThrows() {
        // Arrange
        mockGetResponse("{\"userId\":\"u1\"}");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchWebSocketHash(ACCESS_TOKEN));
    }

    @Test
    void whenServerRejectsWebSocketHashRequestThenFetchWebSocketHashThrowsCommException() {
        // Arrange
        mockGetError(new IOException("Server returned HTTP response code: 401 for URL"));

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchWebSocketHash(ACCESS_TOKEN));
    }

    @Test
    void whenBuildingWebSocketUriThenHashIsAppendedAsQueryParameter() {
        // Act
        URI uri = client.buildWebSocketUri("abc123");

        // Assert
        assertEquals("wss://ws.melcloudhome.com/?hash=abc123", uri.toString());
    }

    @Test
    void whenServerRejectsAControlRequestThenControlAtaUnitThrowsCommException() {
        for (int status : new int[] { 400, 401, 403, 429, 500, 503 }) {
            // Arrange: error bodies are valid JSON, so only the status tells them apart from a success
            mockResponse(status, "{\"message\":\"rejected\"}");

            // Act & Assert
            MelCloudCommException thrown = assertThrows(MelCloudCommException.class,
                    () -> client.controlAtaUnit(ACCESS_TOKEN, UNIT_ID, new MelCloudHomeAtaControlRequest()));
            String message = thrown.getMessage();
            assertNotNull(message);
            assertTrue(message.contains("HTTP " + status), message);
        }
    }

    @Test
    void whenContextRequestIsRejectedWithAJsonBodyThenFetchUserContextThrowsInsteadOfReturningNoUnits() {
        // Arrange
        mockResponse(401, "{\"message\":\"Unauthorized\"}");

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
    }

    @Test
    void whenJettyFailsAnUnauthorizedResponseThenTheStatusIsReported() throws Exception {
        // Arrange: what Jetty does for a 401 without a WWW-Authenticate header
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(401);
        when(httpRequest.send())
                .thenThrow(new ExecutionException(new HttpResponseException("HTTP protocol violation", response)));

        // Act & Assert
        MelCloudCommException thrown = assertThrows(MelCloudCommException.class,
                () -> client.fetchUserContext(ACCESS_TOKEN));
        assertTrue(String.valueOf(thrown.getMessage()).contains("HTTP 401"));
    }

    @Test
    void whenEnergyTelemetryIsNotModifiedThenFetchLatestEnergyKwhReturnsEmpty() throws MelCloudCommException {
        // Arrange
        mockResponse(304, "");

        // Act & Assert
        assertTrue(client.fetchLatestEnergyKwh(ACCESS_TOKEN, UNIT_ID, Instant.EPOCH, Instant.now(),
                MelCloudHomeApiClient.MEASURE_ATA_CUMULATIVE_ENERGY_CONSUMED).isEmpty());
    }

    @Test
    void whenInterruptedWhileWaitingThenTheInterruptFlagIsRestored() throws Exception {
        // Arrange
        when(httpRequest.send()).thenThrow(new InterruptedException());

        // Act & Assert
        assertThrows(MelCloudCommException.class, () -> client.fetchUserContext(ACCESS_TOKEN));
        assertTrue(Thread.interrupted());
    }

    private void mockGetResponse(String body) {
        mockResponse(200, body);
    }

    private void mockResponse(int status, String body) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getContentAsString()).thenReturn(body);
        try {
            when(httpRequest.send()).thenReturn(response);
        } catch (InterruptedException | TimeoutException | ExecutionException e) {
            throw new AssertionError(e);
        }
    }

    private void mockGetError(IOException exception) {
        try {
            when(httpRequest.send()).thenThrow(new ExecutionException(exception));
        } catch (InterruptedException | TimeoutException | ExecutionException e) {
            throw new AssertionError(e);
        }
    }

    private String sentBody() throws IOException {
        ArgumentCaptor<Request.Content> bodyCaptor = ArgumentCaptor.forClass(Request.Content.class);
        verify(httpRequest).body(bodyCaptor.capture());
        assertEquals("application/json", bodyCaptor.getValue().getContentType());
        return Content.Source.asString(bodyCaptor.getValue());
    }

    private String requestedUrl() {
        ArgumentCaptor<String> urlCaptor = ArgumentCaptor.forClass(String.class);
        verify(httpClient).newRequest(urlCaptor.capture());
        return urlCaptor.getValue();
    }
}
