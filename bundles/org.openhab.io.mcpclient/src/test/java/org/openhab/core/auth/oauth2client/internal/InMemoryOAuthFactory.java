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
package org.openhab.core.auth.oauth2client.internal;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.auth.client.oauth2.AccessTokenResponse;
import org.openhab.core.auth.client.oauth2.DeviceCodeResponseDTO;
import org.openhab.core.auth.client.oauth2.OAuthFactory;
import org.openhab.core.io.net.http.HttpClientFactory;

/**
 * Creates the {@link OAuthFactory} of openHAB with a store that keeps everything in memory, unencrypted. It is in the
 * package of the OAuth client, whose store classes are not public, and is meant for tests only.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class InMemoryOAuthFactory {

    /**
     * Creates the factory.
     *
     * @param httpClientFactory the factory of the HTTP clients that send the token requests
     * @return the OAuth factory
     */
    public static OAuthFactory create(HttpClientFactory httpClientFactory) {
        return new OAuthFactoryImpl(httpClientFactory, new Store());
    }

    private static class Store implements OAuthStoreHandler {

        private final Map<String, PersistedParams> params = new ConcurrentHashMap<>();
        private final Map<String, AccessTokenResponse> tokens = new ConcurrentHashMap<>();

        @Override
        public @Nullable AccessTokenResponse loadAccessTokenResponse(String handle) {
            return tokens.get(handle);
        }

        @Override
        public void saveAccessTokenResponse(String handle, @Nullable AccessTokenResponse accessTokenResponse) {
            if (accessTokenResponse == null) {
                tokens.remove(handle);
            } else {
                tokens.put(handle, accessTokenResponse);
            }
        }

        @Override
        public @Nullable DeviceCodeResponseDTO loadDeviceCodeResponse(String handle) {
            return null;
        }

        @Override
        public void saveDeviceCodeResponse(String handle, @Nullable DeviceCodeResponseDTO deviceCodeResponse) {
        }

        @Override
        public void remove(String handle) {
            params.remove(handle);
            tokens.remove(handle);
        }

        @Override
        public void removeAll() {
            params.clear();
            tokens.clear();
        }

        @Override
        public void savePersistedParams(String handle, @Nullable PersistedParams persistedParams) {
            if (persistedParams == null) {
                params.remove(handle);
            } else {
                params.put(handle, persistedParams);
            }
        }

        @Override
        public @Nullable PersistedParams loadPersistedParams(String handle) {
            return params.get(handle);
        }
    }
}
