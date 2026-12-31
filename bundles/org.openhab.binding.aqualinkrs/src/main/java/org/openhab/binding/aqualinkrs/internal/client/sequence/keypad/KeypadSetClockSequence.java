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
package org.openhab.binding.aqualinkrs.internal.client.sequence.keypad;

import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;

/**
 * AllButton menu sequence that sets the panel clock, ported from {@code set_allbutton_time} in AqualinkD's
 * {@code allbutton_aq_programmer.c}.
 * <p>
 * Path: {@code SET TIME}, then step the numeric {@code YEAR}, {@code MONTH}, {@code DAY} fields (increment 1), then
 * select the {@code HOUR} via a sub-menu scan to the exact hour label ({@code "HOUR 7 AM"} / {@code "HOUR 12 PM"} ...,
 * the panel uses 12-hour AM/PM strings rather than a numeric stepper for the hour), then step the {@code MINUTE} field,
 * and finally press {@link KeypadKeys#ENTER} to commit. The C code waits no specific confirmation string after the
 * final
 * ENTER, so this sequence mirrors that and completes once the commit key has been sent.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadSetClockSequence implements MenuSequence<@Nullable Void> {

    private static final String MENU = "SET TIME";

    private final LocalDateTime time;

    /**
     * @param time the local date/time to program into the panel
     */
    public KeypadSetClockSequence(LocalDateTime time) {
        this.time = time;
    }

    @Override
    public String name() {
        return "keypad-set-clock(" + time + ")";
    }

    @Override
    public CompletableFuture<@Nullable Void> run(MenuContext ctx) {
        return KeypadMenu.selectMenuItem(ctx, MENU)
                .thenCompose(ignored -> NumericFieldStepper.byOne("YEAR").stepTo(ctx, time.getYear()))
                .thenCompose(ignored -> NumericFieldStepper.byOne("MONTH").stepTo(ctx, time.getMonthValue()))
                .thenCompose(ignored -> NumericFieldStepper.byOne("DAY").stepTo(ctx, time.getDayOfMonth()))
                .thenCompose(ignored -> KeypadMenu.selectSubMenuItem(ctx, hourLabel(time.getHour())))
                .thenCompose(ignored -> NumericFieldStepper.byOne("MINUTE").stepTo(ctx, time.getMinute()))
                // The panel shows no confirmation after this key.
                .thenCompose(ignored -> KeypadMenu.pressAndWaitSent(ctx, KeypadKeys.ENTER));
    }

    /**
     * Builds the panel's 12-hour {@code "HOUR n AM"} / {@code "HOUR n PM"} label for a 24-hour hour, mirroring the C
     * {@code set_allbutton_time} hour-string construction.
     *
     * @param hour24 the hour in 24-hour form (0..23)
     * @return the exact hour label the HOUR sub-menu displays
     */
    public static String hourLabel(int hour24) {
        if (hour24 == 0) {
            return "HOUR 12 AM";
        }
        if (hour24 == 12) {
            return "HOUR 12 PM";
        }
        if (hour24 < 12) {
            return "HOUR " + hour24 + " AM";
        }
        return "HOUR " + (hour24 - 12) + " PM";
    }
}
