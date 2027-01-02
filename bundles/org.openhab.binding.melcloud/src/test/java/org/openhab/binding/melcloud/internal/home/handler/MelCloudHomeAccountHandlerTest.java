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
package org.openhab.binding.melcloud.internal.home.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.melcloud.internal.MelCloudBindingConstants.THING_TYPE_MELCLOUD_HOME_ACCOUNT;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.melcloud.internal.exceptions.MelCloudCommException;
import org.openhab.binding.melcloud.internal.exceptions.MelCloudHomeAuthException;
import org.openhab.binding.melcloud.internal.exceptions.MelCloudHomeCredentialsException;
import org.openhab.binding.melcloud.internal.home.api.MelCloudHomeApiClient;
import org.openhab.binding.melcloud.internal.home.api.MelCloudHomeAuthService;
import org.openhab.binding.melcloud.internal.home.api.MelCloudHomeTokenResponse;
import org.openhab.binding.melcloud.internal.home.api.dto.MelCloudHomeUserContext;
import org.openhab.binding.melcloud.internal.mock.CallbackMock;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.io.net.http.WebSocketFactory;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

import com.google.gson.Gson;

/**
 * Unit tests for {@link MelCloudHomeAccountHandler}: authentication outcomes and unit-missing notifications.
 *
 * <p>
 * {@code @SuppressWarnings("null")}: Mockito is not designed with null type annotations in mind, so combining it with
 * this {@code @NonNullByDefault} test class produces "unsafe interpretation" compiler advisories with no null-safety
 * benefit.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings({ "null", "unchecked" })
class MelCloudHomeAccountHandlerTest {

    private static final String ACCESS_TOKEN = "access-token";
    private static final String REFRESH_TOKEN = "refresh-token";

    private final CallbackMock callback = new CallbackMock();

    private MelCloudHomeAuthService authService = mock(MelCloudHomeAuthService.class);
    private MelCloudHomeApiClient apiClient = mock(MelCloudHomeApiClient.class);
    private StorageService storageService = mock(StorageService.class);
    private Storage<MelCloudHomeAuthState> storage = mock(Storage.class);
    private WebSocketFactory webSocketFactory = mock(WebSocketFactory.class);

    private MelCloudHomeAccountHandler handler = createHandler();

    @BeforeEach
    void setUp() {
        authService = mock(MelCloudHomeAuthService.class);
        apiClient = mock(MelCloudHomeApiClient.class);
        storageService = mock(StorageService.class);
        storage = mock(Storage.class);
        webSocketFactory = mock(WebSocketFactory.class);
        when(storageService.getStorage(anyString(), any(ClassLoader.class))).thenReturn((Storage) storage);
        handler = createHandler();
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    private MelCloudHomeAccountHandler createHandler() {
        Bridge bridge = BridgeBuilder.create(THING_TYPE_MELCLOUD_HOME_ACCOUNT, "test")
                .withConfiguration(new Configuration(
                        Map.of("username", "user@example.com", "password", "secret", "enableRealtimeUpdates", false)))
                .build();
        MelCloudHomeAccountHandler created = new MelCloudHomeAccountHandler(bridge, authService, apiClient,
                storageService, webSocketFactory);
        created.setCallback(callback);
        return created;
    }

    private static MelCloudHomeTokenResponse tokenResponse() {
        return tokenResponse(ACCESS_TOKEN, REFRESH_TOKEN);
    }

    private static MelCloudHomeTokenResponse tokenResponse(String accessToken, String refreshToken) {
        MelCloudHomeTokenResponse response = new MelCloudHomeTokenResponse();
        response.accessToken = accessToken;
        response.refreshToken = refreshToken;
        response.expiresIn = 3600;
        return response;
    }

    @Test
    void whenLoginSucceedsThenBridgeGoesOnlineAndRefreshTokenIsPersisted() throws Exception {
        // Arrange
        when(authService.login("user@example.com", "secret")).thenReturn(tokenResponse());

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        verify(storage).put(anyString(), eq(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN)));
        assertEquals(ACCESS_TOKEN, handler.getAccessToken());
    }

    @Test
    void whenLoginIsRejectedThenBridgeShowsConfigurationErrorAndHasNoToken() throws Exception {
        // Arrange
        when(authService.login(anyString(), anyString()))
                .thenThrow(new MelCloudHomeCredentialsException("Invalid credentials"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, callback.getStatus().getStatusDetail());
        assertThrows(MelCloudCommException.class, handler::getAccessToken);
    }

    @Test
    void whenLoginFailsTransientlyThenBridgeShowsCommunicationError() throws Exception {
        // Arrange
        when(authService.login(anyString(), anyString())).thenThrow(new MelCloudCommException("Service unavailable"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, callback.getStatus().getStatusDetail());
    }

    @Test
    void whenStoredRefreshTokenFailsTransientlyThenNoFullLoginIsAttempted() throws Exception {
        // Arrange
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN));
        when(authService.refreshToken(REFRESH_TOKEN)).thenThrow(new MelCloudCommException("Timeout"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, callback.getStatus().getStatusDetail());
        verify(authService, never()).login(anyString(), anyString());
    }

    @Test
    void whenStoredRefreshTokenIsRejectedThenFullLoginIsUsed() throws Exception {
        // Arrange
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN));
        when(authService.refreshToken(REFRESH_TOKEN)).thenThrow(new MelCloudHomeAuthException("expired"));
        when(authService.login("user@example.com", "secret")).thenReturn(tokenResponse());

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        verify(authService).login("user@example.com", "secret");
    }

    @Test
    void whenStoredRefreshTokenBelongsToTheConfiguredAccountThenTheSessionIsResumed() throws Exception {
        // Arrange
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN));
        when(authService.refreshToken(REFRESH_TOKEN)).thenReturn(tokenResponse());

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        verify(authService, never()).login(anyString(), anyString());
    }

    @Test
    void whenStoredRefreshTokenBelongsToAnotherAccountThenAFullLoginIsUsed() throws Exception {
        // Arrange: the bridge has been reconfigured with another account's credentials
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("other@example.com", REFRESH_TOKEN));
        when(authService.login("user@example.com", "secret")).thenReturn(tokenResponse());

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        verify(authService, never()).refreshToken(anyString());
        verify(storage).remove(anyString());
        verify(authService).login("user@example.com", "secret");
    }

    @Test
    void whenStoredStateHasNoAccountIdentityThenAFullLoginIsUsed() throws Exception {
        // Arrange: state persisted by an earlier binding version carries no username
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState(null, REFRESH_TOKEN));
        when(authService.login("user@example.com", "secret")).thenReturn(tokenResponse());

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        verify(authService, never()).refreshToken(anyString());
    }

    @Test
    void whenRegisteredUnitIsNotInContextThenListenerIsToldItIsMissing() throws Exception {
        // Arrange
        MelCloudHomeAtaUnitListener listener = mock(MelCloudHomeAtaUnitListener.class);
        when(authService.login(anyString(), anyString())).thenReturn(tokenResponse());
        when(apiClient.fetchUserContext(ACCESS_TOKEN)).thenReturn(new MelCloudHomeUserContext());
        handler.registerAtaUnitListener("unit-1", listener);

        // Act
        handler.initialize();

        // Assert
        verify(listener, timeout(5000)).onAtaUnitMissing();
    }

    @Test
    void whenTheContextHasUnexpectedContentThenPollingContinues() throws Exception {
        // Arrange: explicit nulls override the DTO defaults; the listener must be registered before the first poll
        MelCloudHomeUserContext malformed = new Gson().fromJson("{\"buildings\":null}", MelCloudHomeUserContext.class);
        assertNotNull(malformed);
        CountDownLatch polled = new CountDownLatch(1);
        when(authService.login("user@example.com", "secret")).thenReturn(tokenResponse());
        when(apiClient.fetchUserContext(ACCESS_TOKEN)).thenAnswer(invocation -> {
            polled.countDown();
            return malformed;
        });
        handler.registerAtaUnitListener("unit-1", mock(MelCloudHomeAtaUnitListener.class));

        // Act
        handler.initialize();
        assertTrue(polled.await(5, TimeUnit.SECONDS));

        // Assert: repeated failures are counted like any other failed poll and finally renew the session
        handler.pollContext();
        handler.pollContext();
        verify(authService, timeout(5000).times(2)).login("user@example.com", "secret");
    }

    @Test
    void whenInitializeRunsAgainWhileALoginIsInFlightThenTheSupersededResponseIsIgnored() throws Exception {
        // Arrange: the first login blocks until released, then answers with a token that must never become current
        CountDownLatch firstLoginStarted = new CountDownLatch(1);
        CountDownLatch firstLoginReturned = new CountDownLatch(1);
        CountDownLatch releaseFirstLogin = new CountDownLatch(1);
        AtomicInteger loginCalls = new AtomicInteger();
        when(authService.login(anyString(), anyString())).thenAnswer(invocation -> {
            if (loginCalls.incrementAndGet() == 1) {
                firstLoginStarted.countDown();
                releaseFirstLogin.await(5, TimeUnit.SECONDS);
                firstLoginReturned.countDown();
                return tokenResponse("stale-token", "stale-refresh-token");
            }
            return tokenResponse();
        });

        handler.initialize();
        assertTrue(firstLoginStarted.await(5, TimeUnit.SECONDS), "the first login should have started");

        // Act: a second initialize() supersedes the round whose login is still in flight
        handler.initialize();
        callback.waitForOnline();
        releaseFirstLogin.countDown();
        assertTrue(firstLoginReturned.await(5, TimeUnit.SECONDS), "the first login should have returned");

        // Assert: poll for a bounded window, since the superseded round would publish right after its login returned
        Instant deadline = Instant.now().plusSeconds(1);
        while (Instant.now().isBefore(deadline)) {
            assertEquals(ACCESS_TOKEN, handler.getAccessToken(), "a superseded round must not replace the token");
            Thread.sleep(20);
        }
        verify(storage, times(1)).put(anyString(), any());
        verify(storage).put(anyString(), eq(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN)));
    }

    @Test
    void whenLoginCannotBeCompletedThenBridgeShowsCommunicationErrorInsteadOfConfigurationError() throws Exception {
        // Arrange: e.g. a blocked request, which says nothing about the credentials
        when(authService.login(anyString(), anyString())).thenThrow(new MelCloudHomeAuthException("HTTP 403"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, callback.getStatus().getStatusDetail());
    }

    @Test
    void whenPollsKeepFailingAfterASuccessfulReloginThenBridgeStaysOfflineUntilAPollSucceeds() throws Exception {
        // Arrange: authentication works, polling does not
        when(authService.login(anyString(), anyString())).thenReturn(tokenResponse());
        when(apiClient.fetchUserContext(ACCESS_TOKEN)).thenThrow(new MelCloudCommException("HTTP 500"));
        handler.initialize();
        callback.waitForOnline();
        handler.registerAtaUnitListener("unit-1", mock(MelCloudHomeAtaUnitListener.class));

        // Act
        for (int i = 0; i < 3; i++) {
            handler.pollContext();
        }

        // Assert: the relogin triggered by the third failure succeeds without bringing the bridge back online
        verify(authService, timeout(5000).times(2)).login(anyString(), anyString());
        verify(storage, timeout(5000).times(2)).put(anyString(), any());
        Thread.sleep(300);
        assertEquals(ThingStatus.OFFLINE, callback.getStatus().getStatus());

        // Act & Assert: the next successful poll does
        doReturn(new MelCloudHomeUserContext()).when(apiClient).fetchUserContext(ACCESS_TOKEN);
        handler.pollContext();
        callback.waitForOnline();
    }

    @Test
    void whenTokenLifetimeIsMissingThenTheTokenIsNotRenewedInALoop() throws Exception {
        // Arrange
        MelCloudHomeTokenResponse response = tokenResponse();
        response.expiresIn = 0;
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN));
        when(authService.refreshToken(REFRESH_TOKEN)).thenReturn(response);

        // Act
        handler.initialize();
        callback.waitForOnline();
        Thread.sleep(500);

        // Assert
        verify(authService, times(1)).refreshToken(REFRESH_TOKEN);
    }

    @Test
    void whenARenewalIsInProgressThenFailingPollsDoNotStartASecondOne() throws Exception {
        // Arrange: the first renewal succeeds, the second one blocks until released
        CountDownLatch renewalStarted = new CountDownLatch(1);
        CountDownLatch releaseRenewal = new CountDownLatch(1);
        AtomicInteger renewals = new AtomicInteger();
        when(storage.get(anyString())).thenReturn(new MelCloudHomeAuthState("user@example.com", REFRESH_TOKEN));
        when(authService.refreshToken(REFRESH_TOKEN)).thenAnswer(invocation -> {
            if (renewals.incrementAndGet() > 1) {
                renewalStarted.countDown();
                releaseRenewal.await(5, TimeUnit.SECONDS);
            }
            return tokenResponse();
        });
        when(apiClient.fetchUserContext(ACCESS_TOKEN)).thenThrow(new MelCloudCommException("HTTP 401"));
        handler.initialize();
        callback.waitForOnline();
        handler.registerAtaUnitListener("unit-1", mock(MelCloudHomeAtaUnitListener.class));
        for (int i = 0; i < 3; i++) {
            handler.pollContext();
        }
        assertTrue(renewalStarted.await(5, TimeUnit.SECONDS), "failing polls should have requested a renewal");

        // Act: unregistering resets the failure count, so three more failures request another renewal
        handler.unregisterAtaUnitListener("unit-1");
        handler.pollContext();
        handler.registerAtaUnitListener("unit-1", mock(MelCloudHomeAtaUnitListener.class));
        for (int i = 0; i < 3; i++) {
            handler.pollContext();
        }
        verify(apiClient, timeout(5000).times(6)).fetchUserContext(ACCESS_TOKEN);
        Thread.sleep(200);

        // Assert
        assertEquals(2, renewals.get());
        releaseRenewal.countDown();
    }

    @Test
    void whenDisposedWhileAPollIsRunningThenItsResultIsNotPublished() throws Exception {
        // Arrange
        CountDownLatch pollStarted = new CountDownLatch(1);
        CountDownLatch releasePoll = new CountDownLatch(1);
        MelCloudHomeAtaUnitListener listener = mock(MelCloudHomeAtaUnitListener.class);
        when(authService.login(anyString(), anyString())).thenReturn(tokenResponse());
        when(apiClient.fetchUserContext(ACCESS_TOKEN)).thenAnswer(invocation -> {
            pollStarted.countDown();
            releasePoll.await(5, TimeUnit.SECONDS);
            return new MelCloudHomeUserContext();
        });
        handler.registerAtaUnitListener("unit-1", listener);
        handler.initialize();
        assertTrue(pollStarted.await(5, TimeUnit.SECONDS), "the poll should have started");

        // Act
        handler.dispose();
        releasePoll.countDown();

        // Assert
        verify(listener, after(300).never()).onAtaUnitMissing();
    }
}
