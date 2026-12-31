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
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuSequence;

/**
 * AllButton menu sequence that sets a heater (or freeze-protection) temperature setpoint, ported from
 * {@code set_allbutton_pool_heater_temps}, {@code set_allbutton_spa_heater_temps} and
 * {@code set_allbutton_freeze_heater_temps} in AqualinkD's {@code allbutton_aq_programmer.c}.
 * <p>
 * Each {@link Target} captures the menu path the C code walks for that setpoint:
 * <ul>
 * <li>{@link Target#POOL}: {@code SET TEMP} &rarr; {@code SET POOL TEMP}, step the {@code POOL} field, confirm with
 * {@code "POOL TEMP IS SET TO"}.</li>
 * <li>{@link Target#SPA}: {@code SET TEMP} &rarr; {@code SET SPA TEMP}, step the {@code SPA} field, confirm with
 * {@code "SPA TEMP IS SET TO"}.</li>
 * <li>{@link Target#FREEZE}: {@code SYSTEM SETUP} &rarr; {@code FRZ PROTECT} &rarr; {@code TEMP SETTING}, step the
 * {@code FRZ} field, confirm with {@code "FREEZE PROTECTION IS SET TO"}.</li>
 * </ul>
 * The setpoint is stepped by one degree per RIGHT/LEFT press via {@link NumericFieldStepper}, exactly as
 * {@code setAqualinkNumericField} does.
 * <p>
 * Only the standard dual-device labels are implemented. The single-device-panel relabel
 * (POOL&rarr;TEMP1 / SPA&rarr;TEMP2) and its transient {@code "MUST BE SET"} warning handling are not
 * supported.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadSetSetpointSequence implements MenuSequence<@Nullable Void> {

    /**
     * The three setpoint kinds an AllButton panel can program, each with its menu path, field label and confirmation.
     */
    public enum Target {
        POOL("SET TEMP", "SET POOL TEMP", "POOL", "POOL TEMP IS SET TO"),
        SPA("SET TEMP", "SET SPA TEMP", "SPA", "SPA TEMP IS SET TO"),
        FREEZE("SYSTEM SETUP", "FRZ PROTECT", "FRZ", "FREEZE PROTECTION IS SET TO");

        private final String menu;
        private final String subMenu;
        private final String fieldLabel;
        private final String confirmation;

        Target(String menu, String subMenu, String fieldLabel, String confirmation) {
            this.menu = menu;
            this.subMenu = subMenu;
            this.fieldLabel = fieldLabel;
            this.confirmation = confirmation;
        }
    }

    private final Target target;
    private final int degrees;

    /**
     * @param target which setpoint to program
     * @param degrees the target temperature in the panel's display unit (whole degrees)
     */
    public KeypadSetSetpointSequence(Target target, int degrees) {
        this.target = target;
        this.degrees = degrees;
    }

    @Override
    public String name() {
        return "keypad-set-setpoint(" + target + "=" + degrees + ")";
    }

    @Override
    public CompletableFuture<@Nullable Void> run(MenuContext ctx) {
        CompletableFuture<@Nullable Void> navigated = KeypadMenu.selectMenuItem(ctx, target.menu)
                .thenCompose(ignored -> KeypadMenu.selectSubMenuItem(ctx, target.subMenu));
        if (target == Target.FREEZE) {
            // FRZ PROTECT lives under SYSTEM SETUP, one level deeper: SYSTEM SETUP -> FRZ PROTECT -> TEMP SETTING.
            navigated = navigated.thenCompose(ignored -> KeypadMenu.selectSubMenuItem(ctx, "TEMP SETTING"));
        }
        return navigated.thenCompose(ignored -> NumericFieldStepper.byOne(target.fieldLabel).stepTo(ctx, degrees))
                .thenCompose(ignored -> ctx.awaitDisplay(KeypadMenu.containsIgnoreCase(target.confirmation),
                        KeypadMenu.STEP_TIMEOUT))
                .thenApply(snapshot -> null);
    }
}
