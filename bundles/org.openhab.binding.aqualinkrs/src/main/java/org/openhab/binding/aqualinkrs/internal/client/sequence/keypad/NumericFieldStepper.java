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

import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;

/**
 * Reusable "step a displayed numeric field to a target value" helper for the AllButton keypad, ported from
 * {@code setAqualinkNumericField_new} in AqualinkD's {@code allbutton_aq_programmer.c}.
 * <p>
 * Given the line prefix that labels the field (e.g. {@code "POOL"}, {@code "POOL SP"}, {@code "YEAR"}), it reads the
 * value currently shown after that label, then presses {@link KeypadKeys#RIGHT} to increment or {@link KeypadKeys#LEFT}
 * to decrement (by {@code increment} per press), re-reads the freshly displayed value, and repeats until the value
 * equals the target, finally pressing {@link KeypadKeys#ENTER} to confirm.
 * <p>
 * It is a thin, named facade over {@link KeypadMenu#setNumericField}: the actual recursive async loop lives there so
 * the
 * menu sequences and this stepper share one implementation.
 *
 * @param fieldLabel the line prefix identifying the field
 * @param increment how much one RIGHT/LEFT press changes the displayed value
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public record NumericFieldStepper(String fieldLabel, int increment) {

    /** A stepper for a field whose value changes by one per RIGHT/LEFT press (temperatures, clock fields). */
    public static NumericFieldStepper byOne(String fieldLabel) {
        return new NumericFieldStepper(fieldLabel, 1);
    }

    /** A stepper for a field whose value changes by five per RIGHT/LEFT press (the SWG output percent). */
    public static NumericFieldStepper byFive(String fieldLabel) {
        return new NumericFieldStepper(fieldLabel, 5);
    }

    /**
     * Steps the field to {@code target}.
     *
     * @param ctx the menu context
     * @param target the value to reach
     * @return a future completing once the field equals {@code target} and ENTER has been pressed
     */
    public CompletableFuture<@Nullable Void> stepTo(MenuContext ctx, int target) {
        return KeypadMenu.setNumericField(ctx, fieldLabel, target, increment);
    }
}
