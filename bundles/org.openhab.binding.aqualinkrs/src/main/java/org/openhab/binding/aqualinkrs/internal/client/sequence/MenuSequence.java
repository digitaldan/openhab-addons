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
package org.openhab.binding.aqualinkrs.internal.client.sequence;

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A single menu-navigation operation against the panel, producing a result of type {@code T}. Each sequence is the
 * asynchronous analogue of one AqualinkD programming function (e.g. set a heater setpoint): it drives the panel through
 * its menus by pressing keys and awaiting display responses via the supplied {@link MenuContext}.
 * <p>
 * Implementations describe <em>what</em> to do; the {@link SequenceRunner} owns <em>when</em> (serialized, one at a
 * time) and supplies the {@link MenuContext}. A sequence's {@link #run(MenuContext)} executes on the runner's
 * single-threaded executor, so a sequence body may compose futures freely without worrying about concurrent sequences.
 *
 * @param <T> the result type produced by this sequence
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public interface MenuSequence<T> {

    /**
     * @return a short human-readable name for logging and diagnostics.
     */
    String name();

    /**
     * Runs this sequence using {@code ctx}. The returned future completes with the result, or exceptionally if the
     * sequence fails, times out awaiting a display, or is cancelled.
     *
     * @param ctx the per-run context providing key presses and display awaits
     * @return a future completing with the sequence result
     */
    CompletableFuture<T> run(MenuContext ctx);
}
