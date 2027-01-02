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
package org.openhab.binding.melcloud.internal.exceptions;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Signals that the MELCloud Home login page explicitly rejected the username or password, so another attempt with the
 * same credentials is pointless.
 *
 * @author Stephane Leclerc - Initial contribution
 */
@NonNullByDefault
public class MelCloudHomeCredentialsException extends MelCloudHomeAuthException {

    private static final long serialVersionUID = 1L;

    public MelCloudHomeCredentialsException(String message) {
        super(message);
    }
}
