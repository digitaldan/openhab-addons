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

import java.time.Duration;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.iface.DisplaySnapshot;
import org.openhab.binding.aqualinkrs.internal.client.sequence.MenuContext;

/**
 * Reusable AllButton menu-navigation building blocks shared by the concrete keypad sequences, faithfully ported from
 * the
 * navigation helpers in AqualinkD's {@code allbutton_aq_programmer.c}:
 * <ul>
 * <li>{@link #selectMenuItem} mirrors {@code select_menu_item}: press {@link KeypadKeys#MENU}, wait for the menu to
 * open, then scan its items for the target label.</li>
 * <li>{@link #selectSubMenuItem} mirrors {@code select_sub_menu_item}: press {@link KeypadKeys#RIGHT} until the
 * displayed item contains the target label, then press {@link KeypadKeys#ENTER}. Each key is driven one-per-poll via
 * {@link MenuContext#awaitKeySent} ({@code waitfor_queue2empty}) so the panel does not time the menu back out.</li>
 * <li>{@link #setNumericField} mirrors {@code setAqualinkNumericField_new}: read the value displayed after a label,
 * press {@link KeypadKeys#RIGHT}/{@link KeypadKeys#LEFT} to step toward the target, and {@link KeypadKeys#ENTER} to
 * confirm.</li>
 * </ul>
 * Every operation is asynchronous: it composes {@link CompletableFuture}s returned by
 * {@link MenuContext#awaitDisplay} instead of blocking, so the single sequence thread is never parked.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class KeypadMenu {

    /** Per-step await timeout, generous enough for the panel's ~1 s poll cadence. */
    public static final Duration STEP_TIMEOUT = Duration.ofSeconds(8);

    /** Per-scan budget: how long to wait for the target item to appear after a RIGHT before advancing again. */
    public static final Duration SCAN_STEP_TIMEOUT = Duration.ofSeconds(2);

    /** How long to wait for an armed key to be transmitted to the panel ({@code waitfor_queue2empty}). */
    public static final Duration KEY_SENT_TIMEOUT = Duration.ofSeconds(4);

    /** Maximum {@link KeypadKeys#RIGHT} presses while scanning sub-menus ({@code wait_messages = 28}). */
    public static final int MAX_SUBMENU_SCANS = 28;

    /** Maximum numeric stepping iterations (the C safety cap of 100). */
    public static final int MAX_STEPS = 120;

    private KeypadMenu() {
    }

    /**
     * Ports {@code select_menu_item}: press MENU, wait for the panel to respond (the menu appears), then scan to the
     * given top-level menu label and ENTER it.
     *
     * @param ctx the menu context
     * @param menuLabel the top-level menu label to select (e.g. {@code "SET TEMP"})
     * @return a future completing once the menu has been entered
     */
    public static CompletableFuture<@Nullable Void> selectMenuItem(MenuContext ctx, String menuLabel) {
        return pressAndWaitSent(ctx, KeypadKeys.MENU)
                // Let the menu actually open (the panel's first response) before scanning.
                .thenCompose(ignored -> ctx.awaitDisplay(any(), STEP_TIMEOUT))
                .thenCompose(ignored -> selectSubMenuItem(ctx, menuLabel));
    }

    /**
     * Ports {@code select_sub_menu_item}: scan menu items by repeatedly pressing RIGHT until the displayed item
     * contains
     * {@code subMenuLabel}, then press ENTER.
     *
     * @param ctx the menu context
     * @param subMenuLabel the menu label to select
     * @return a future completing once the item has been entered
     */
    public static CompletableFuture<@Nullable Void> selectSubMenuItem(MenuContext ctx, String subMenuLabel) {
        return scan(ctx, subMenuLabel, MAX_SUBMENU_SCANS);
    }

    /**
     * Tight scan loop faithful to {@code select_sub_menu_item}: check the <em>current</em> message first
     * ({@code stristr(last_message, item)}); if it is the target, ENTER it; otherwise press RIGHT, wait for the panel's
     * next message, and repeat. Driving exactly one key per message cycle keeps the on-screen menu alive (a slow
     * cadence
     * lets the panel time the menu out back to its idle display), and checking the current message first avoids
     * skipping
     * a target that is already shown.
     */
    private static CompletableFuture<@Nullable Void> scan(MenuContext ctx, String label, int remaining) {
        Predicate<DisplaySnapshot> matcher = containsIgnoreCase(label);
        if (ctx.lastDisplay().filter(matcher).isPresent()) {
            return enterCurrentItem(ctx);
        }
        if (remaining <= 0) {
            return failed("menu item '" + label + "' not found after " + MAX_SUBMENU_SCANS + " scans");
        }
        // Press RIGHT and wait until it has actually been transmitted before looking for the item: this keeps the menu
        // driven at a steady cadence (so the panel does not time it back out to the idle display) and prevents the key
        // being overwritten before it is sent.
        return pressAndWaitSent(ctx, KeypadKeys.RIGHT)
                .thenCompose(ignored -> ctx.awaitDisplay(matcher, SCAN_STEP_TIMEOUT).handle((snap, err) -> err))
                .thenCompose(err -> {
                    if (err == null) {
                        return enterCurrentItem(ctx);
                    }
                    if (unwrap(err) instanceof java.util.concurrent.TimeoutException) {
                        return scan(ctx, label, remaining - 1);
                    }
                    return failed("error scanning for menu item '" + label + "': " + unwrap(err));
                });
    }

    /**
     * Presses ENTER on the currently displayed item, waits for the key to be transmitted, then waits for the panel's
     * response (the sub-menu/field appearing), mirroring {@code send_cmd(KEY_ENTER); waitForMessage(NULL, 1)}.
     */
    private static CompletableFuture<@Nullable Void> enterCurrentItem(MenuContext ctx) {
        return pressAndWaitSent(ctx, KeypadKeys.ENTER).thenCompose(ignored -> ctx.awaitDisplay(any(), STEP_TIMEOUT))
                .thenApply(s -> null);
    }

    /**
     * Arms a key and completes only once it has actually been transmitted to the panel (the {@code waitfor_queue2empty}
     * analogue), so callers drive the menu at a steady one-key-per-poll cadence.
     */
    static CompletableFuture<@Nullable Void> pressAndWaitSent(MenuContext ctx, int keyCode) {
        long before = ctx.keysSent();
        ctx.press(keyCode);
        return ctx.awaitKeySent(before, KEY_SENT_TIMEOUT);
    }

    private static @Nullable Throwable unwrap(@Nullable Throwable error) {
        if (error instanceof java.util.concurrent.CompletionException && error.getCause() != null) {
            return error.getCause();
        }
        return error;
    }

    /**
     * Ports {@code setAqualinkNumericField_new}: await the field line (starting with {@code fieldLabel}), parse the
     * current value, step RIGHT (increment) / LEFT (decrement) toward {@code target}, and ENTER when matched.
     *
     * @param ctx the menu context
     * @param fieldLabel the line prefix identifying the field (e.g. {@code "POOL"}, {@code "POOL SP"}, {@code "YEAR"})
     * @param target the target value to reach
     * @param increment how much one RIGHT/LEFT press changes the value (1 for temps, 5 for SWG percent)
     * @return a future completing once the field equals {@code target} and ENTER has been sent. If the target cannot be
     *         reached the menu is cancelled and the future fails.
     */
    public static CompletableFuture<@Nullable Void> setNumericField(MenuContext ctx, String fieldLabel, int target,
            int increment) {
        // First read: wait for the field screen showing the current value (any value), then begin stepping.
        return ctx.awaitDisplay(numericFieldShowing(fieldLabel, null), STEP_TIMEOUT)
                .thenCompose(snapshot -> stepNumeric(ctx, fieldLabel, target, increment, snapshot, MAX_STEPS))
                .handle((ignored, error) -> error == null ? CompletableFuture.<@Nullable Void> completedFuture(null)
                        : cancelMenu(ctx, error))
                .thenCompose(future -> future);
    }

    private static CompletableFuture<@Nullable Void> cancelMenu(MenuContext ctx, Throwable cause) {
        return pressAndWaitSent(ctx, KeypadKeys.CANCEL).handle((ignored, error) -> cause)
                .thenCompose(CompletableFuture::failedFuture);
    }

    private static CompletableFuture<@Nullable Void> stepNumeric(MenuContext ctx, String fieldLabel, int target,
            int increment, DisplaySnapshot snapshot, int remaining) {
        OptionalInt current = parseValueAfterLabel(snapshot, fieldLabel);
        if (current.isEmpty()) {
            return failed("could not parse value for field '" + fieldLabel + "' from: " + snapshot.text());
        }
        int value = current.getAsInt();
        if (value == target) {
            return pressAndWaitSent(ctx, KeypadKeys.ENTER);
        }
        if (remaining <= 0 || (target - value) % increment != 0) {
            return failed("cannot set '" + fieldLabel + "' to " + target + ", it shows " + value);
        }
        ctx.press(value < target ? KeypadKeys.RIGHT : KeypadKeys.LEFT);
        // Wait for the field to redisplay with a value different from the one we just acted on (the press took effect),
        // so a still-cached stale screen does not cause a double step.
        return ctx.awaitDisplay(numericFieldShowing(fieldLabel, value), STEP_TIMEOUT)
                .thenCompose(next -> stepNumeric(ctx, fieldLabel, target, increment, next, remaining - 1));
    }

    /**
     * A predicate for a numeric-field screen: a line starting with {@code fieldLabel} that carries a parseable integer,
     * optionally requiring that integer to differ from {@code excludeValue} (used to wait out a stale cached screen
     * after a step press).
     */
    private static Predicate<DisplaySnapshot> numericFieldShowing(String fieldLabel, @Nullable Integer excludeValue) {
        Predicate<DisplaySnapshot> startsWith = startsWithIgnoreCase(fieldLabel);
        return snapshot -> {
            if (!startsWith.test(snapshot)) {
                return false;
            }
            OptionalInt parsed = parseValueAfterLabel(snapshot, fieldLabel);
            if (parsed.isEmpty()) {
                return false;
            }
            return excludeValue == null || parsed.getAsInt() != excludeValue;
        };
    }

    /**
     * Parses the first integer that appears after {@code label} on the matching display line, mirroring the C
     * {@code sscanf(&last_message[strlen(label)], "%*[^0-9]%d", &current)}.
     *
     * @param snapshot the display snapshot
     * @param label the line prefix to skip before reading the integer
     * @return the parsed integer, or empty if none is present
     */
    public static OptionalInt parseValueAfterLabel(DisplaySnapshot snapshot, String label) {
        String upperLabel = label.toUpperCase(Locale.ROOT);
        for (String line : snapshot.lines()) {
            String upperLine = line.toUpperCase(Locale.ROOT);
            int idx = upperLine.indexOf(upperLabel);
            if (idx < 0) {
                continue;
            }
            return firstInteger(line.substring(idx + label.length()));
        }
        return OptionalInt.empty();
    }

    private static OptionalInt firstInteger(String rest) {
        int i = 0;
        int n = rest.length();
        while (i < n && (rest.charAt(i) < '0' || rest.charAt(i) > '9')) {
            i++;
        }
        int start = i;
        while (i < n && rest.charAt(i) >= '0' && rest.charAt(i) <= '9') {
            i++;
        }
        if (i == start) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(rest.substring(start, i)));
        } catch (NumberFormatException e) {
            return OptionalInt.empty();
        }
    }

    /**
     * @param substring the substring to test for
     * @return a predicate matching any snapshot whose text contains {@code substring}, case-insensitively
     */
    public static Predicate<DisplaySnapshot> containsIgnoreCase(String substring) {
        String upper = substring.toUpperCase(Locale.ROOT);
        return snapshot -> snapshot.lines().stream().anyMatch(line -> line.toUpperCase(Locale.ROOT).contains(upper));
    }

    /**
     * @param prefix the prefix to test for
     * @return a predicate matching any snapshot with a line starting with {@code prefix}, case-insensitively (the C
     *         {@code '^'} start-anchor rule)
     */
    public static Predicate<DisplaySnapshot> startsWithIgnoreCase(String prefix) {
        String upper = prefix.toUpperCase(Locale.ROOT);
        return snapshot -> snapshot.lines().stream()
                .anyMatch(line -> line.trim().toUpperCase(Locale.ROOT).startsWith(upper));
    }

    private static Predicate<DisplaySnapshot> any() {
        return snapshot -> true;
    }

    private static <T> CompletableFuture<T> failed(String message) {
        return CompletableFuture.failedFuture(new IllegalStateException(message));
    }
}
