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
package org.openhab.binding.aqualinkrs.internal.client.tools;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.aqualinkrs.internal.client.ClientFacade;
import org.openhab.binding.aqualinkrs.internal.client.ClientSettings;
import org.openhab.binding.aqualinkrs.internal.client.DefaultPoolController;
import org.openhab.binding.aqualinkrs.internal.client.command.Commands;
import org.openhab.binding.aqualinkrs.internal.client.command.PanelCommand;
import org.openhab.binding.aqualinkrs.internal.client.device.Chlorinator;
import org.openhab.binding.aqualinkrs.internal.client.device.ColorLight;
import org.openhab.binding.aqualinkrs.internal.client.device.Device;
import org.openhab.binding.aqualinkrs.internal.client.device.VariableSpeedPump;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.Switchable;
import org.openhab.binding.aqualinkrs.internal.client.device.capability.TemperatureSettable;
import org.openhab.binding.aqualinkrs.internal.client.equipment.DeviceReadFlag;
import org.openhab.binding.aqualinkrs.internal.client.event.DeviceStateChanged;
import org.openhab.binding.aqualinkrs.internal.client.event.PanelEvent;
import org.openhab.binding.aqualinkrs.internal.client.iface.InterfaceKind;
import org.openhab.binding.aqualinkrs.internal.client.sensor.Thermal;
import org.openhab.binding.aqualinkrs.internal.client.transport.Rs485Link;
import org.openhab.binding.aqualinkrs.internal.client.value.PowerState;
import org.openhab.binding.aqualinkrs.internal.client.value.Temperature;
import org.openhab.binding.aqualinkrs.internal.client.value.TemperatureUnit;

/**
 * A standalone command-line harness for exercising the Aqualink RS client against real hardware without running
 * openHAB. It opens a connection (a {@code tcp://host:port} serial-over-network bridge or a local serial device),
 * starts a {@link DefaultPoolController}, prints decoded state and events in real time, and accepts interactive
 * commands on stdin.
 * <p>
 * Run it with the exec plugin (uses the test classpath so jSerialComm is available):
 *
 * <pre>
 * mvn -o -pl bundles/org.openhab.binding.aqualinkrs test-compile exec:java \
 *     -Dexec.classpathScope=test \
 *     -Dexec.mainClass=org.openhab.binding.aqualinkrs.internal.client.tools.AqualinkCli \
 *     -Dexec.args="tcp://192.168.1.50:2001 allbutton"
 * </pre>
 *
 * For a directly attached adapter pass the device path instead, e.g. {@code -Dexec.args="/dev/ttyUSB0 allbutton"}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public final class AqualinkCli {

    private AqualinkCli() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            print("Usage: AqualinkCli <connection> [interface] [readFlags]");
            print("  connection : tcp://host:port  OR  a serial device path (e.g. /dev/ttyUSB0)");
            print("  interface  : allbutton | onetouch | iaqtouch | pda   (default allbutton)");
            print("  readFlags  : all | none | comma list of chlorinator,pumps,heaters,chemistry,lights (default all)");
            return;
        }

        String connection = args[0];
        InterfaceKind kind = parseInterface(args.length > 1 ? args[1] : "allbutton");
        String readSpec = "all";
        if (args.length > 2 && !"debug".equals(args[2]) && !args[2].toLowerCase(Locale.ROOT).startsWith("id=")) {
            readSpec = args[2];
        }
        EnumSet<DeviceReadFlag> readFlags = parseReadFlags(readSpec);

        Rs485Link link = openLink(connection);
        print("Connecting via " + connection + " as " + kind + " reading " + readFlags);

        boolean debug = java.util.Arrays.asList(args).contains("debug");
        boolean busmap = java.util.Arrays.asList(args).contains("busmap");
        int emulatedAddress = parseEmulatedAddress(args);

        // Reopen from the original connection string so the CLI survives a ser2net / bridge restart, exercising the
        // same auto-reconnect path the binding uses.
        ClientFacade facade = new ClientFacade(link, ClientSettings.defaults(kind, readFlags, emulatedAddress),
                () -> openLink(connection));
        if (busmap) {
            // Promiscuous bus map: log each distinct (dest,cmd) pair once so we can see which addresses the master
            // drives - in particular whether it polls the iAqualink slots (0xa0-0xa3) we'd need to claim to request
            // binary status, and whether 0x70/0x71/0x72 status packets already flow. Also dumps the full payload of any
            // 0x70/0x71/0x72 seen, to harvest real capture fixtures from this panel.
            java.util.Set<Integer> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
            java.util.Map<Integer, String> lastStatus = new java.util.concurrent.ConcurrentHashMap<>();
            facade.setFrameTap(new org.openhab.binding.aqualinkrs.internal.client.BusEngine.FrameTap() {
                @Override
                public void inbound(org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame frame,
                        boolean owned) {
                    int dest = frame.destination();
                    int cmd = frame.command();
                    if (seen.add((dest << 8) | cmd)) {
                        print(String.format(Locale.ROOT, "BUSMAP dest=0x%02x cmd=0x%02x%s", dest, cmd,
                                owned ? " (ours)" : ""));
                    }
                    // AllButton STATUS (CMD_STATUS 0x02) LED bytes: AqualinkD's processLEDstate decodes circuit on/off
                    // from these (2 bits per LED). Dump the payload only when it CHANGES so we can correlate an LED bit
                    // flip with a device toggle and derive the LED->circuit map for this panel.
                    if (owned && cmd == 0x02) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < frame.payloadLength(); i++) {
                            sb.append(String.format(Locale.ROOT, "%02x ", frame.byteAt(i) & 0xff));
                        }
                        String hex = sb.toString().trim();
                        if (!hex.equals(lastStatus.put(dest, hex))) {
                            print(String.format(Locale.ROOT, "LEDSTATUS dest=0x%02x len=%d | %s", dest,
                                    frame.payloadLength(), hex));
                        }
                    }
                    if (cmd == 0x70 || cmd == 0x71 || cmd == 0x72) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < frame.payloadLength(); i++) {
                            sb.append(String.format(Locale.ROOT, "%02x ", frame.byteAt(i) & 0xff));
                        }
                        print(String.format(Locale.ROOT, "IAQSTATUS dest=0x%02x cmd=0x%02x len=%d | %s", dest, cmd,
                                frame.payloadLength(), sb.toString().trim()));
                    }
                    // Heater PING (CMD_JXI_PING 0x0c): AqualinkD reads water temp + pool/spa setpoints from this
                    // panel->heater frame. Dump it (any heater/heat-pump dest) to confirm the byte layout on this bus.
                    if (cmd == 0x0c) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < frame.payloadLength(); i++) {
                            sb.append(String.format(Locale.ROOT, "%02x ", frame.byteAt(i) & 0xff));
                        }
                        print(String.format(Locale.ROOT, "HEATERPING dest=0x%02x len=%d | %s", dest,
                                frame.payloadLength(), sb.toString().trim()));
                    }
                }

                @Override
                public void outbound(byte[] bytes) {
                }
            });
        } else if (debug) {
            facade.setFrameTap(new org.openhab.binding.aqualinkrs.internal.client.BusEngine.FrameTap() {
                @Override
                public void inbound(org.openhab.binding.aqualinkrs.internal.client.frame.BusFrame frame,
                        boolean owned) {
                    if (owned) {
                        // Dump page frames (PAGE_START 0x23 / PAGE_BUTTON 0x24 / PAGE_MSG 0x25 / PAGE_END 0x28) with
                        // their payload so the OneTouch page (0x4d) render can be inspected byte-for-byte.
                        int cmd = frame.command();
                        if (cmd == 0x23 || cmd == 0x24 || cmd == 0x25 || cmd == 0x28) {
                            StringBuilder sb = new StringBuilder();
                            for (int i = 0; i < frame.payloadLength(); i++) {
                                sb.append(String.format(Locale.ROOT, "%02x ", frame.byteAt(i) & 0xff));
                            }
                            print(String.format(Locale.ROOT, "  <- page cmd=0x%02x | %s", cmd, sb.toString().trim()));
                        }
                    }
                }

                @Override
                public void outbound(byte[] bytes) {
                    print("  -> reply " + toHex(bytes));
                }
            });
        }
        DefaultPoolController controller = new DefaultPoolController(facade);
        controller.addListener(AqualinkCli::printEvent);

        Runtime.getRuntime().addShutdownHook(new Thread(controller::close));
        controller.start();

        print("Started. Type 'help' for commands, 'quit' to exit.");
        runCommandLoop(controller, facade);
        controller.close();
        print("Bye.");
    }

    private static Rs485Link openLink(String connection) throws IOException {
        String c = connection.trim();
        String lower = c.toLowerCase(Locale.ROOT);
        if (lower.startsWith("tcp://") || lower.startsWith("socket://")) {
            URI uri = URI.create(c);
            int port = uri.getPort();
            String host = uri.getHost();
            if (host == null || port < 0) {
                throw new IOException("Invalid tcp connection, expected tcp://host:port");
            }
            return new SocketLink(host, port);
        }
        return new SerialPortLink(c);
    }

    private static void runCommandLoop(DefaultPoolController controller, ClientFacade facade) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            String[] parts = line.trim().split("\\s+");
            String cmd = parts[0].toLowerCase(Locale.ROOT);
            try {
                if (cmd.isEmpty()) {
                    continue;
                } else if ("quit".equals(cmd) || "exit".equals(cmd)) {
                    return;
                } else if ("help".equals(cmd)) {
                    printHelp();
                } else if ("state".equals(cmd)) {
                    printState(controller);
                } else if ("devices".equals(cmd)) {
                    printDevices(controller);
                } else if ("setpoints".equals(cmd)) {
                    querySetpoints(controller, facade);
                } else if ("on".equals(cmd) || "off".equals(cmd)) {
                    power(controller, parts, "on".equals(cmd));
                } else if ("setpoint".equals(cmd)) {
                    setpoint(controller, parts);
                } else if ("swg".equals(cmd)) {
                    swg(controller, parts);
                } else if ("color".equals(cmd)) {
                    color(controller, parts);
                } else if ("colorpage".equals(cmd)) {
                    colorpage(controller, facade, parts);
                } else if ("devpages".equals(cmd)) {
                    devpages(facade);
                } else if ("onetouchpage".equals(cmd)) {
                    onetouchpage(facade);
                } else if ("scenes".equals(cmd)) {
                    scenes(controller, facade);
                } else if ("rpm".equals(cmd)) {
                    rpm(controller, parts);
                } else if ("synctime".equals(cmd)) {
                    synctime(controller);
                } else {
                    print("Unknown command '" + cmd + "'. Type 'help'.");
                }
            } catch (RuntimeException e) {
                print("Error: " + e.getMessage());
            }
        }
    }

    private static void querySetpoints(DefaultPoolController controller, ClientFacade facade) {
        print("> querying setpoints (navigating the panel menu) ...");
        try {
            facade.refreshSetpoints().get(25, TimeUnit.SECONDS);
            print("  done");
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String msg = cause.getMessage();
            print("  failed: " + (msg != null ? msg : cause.toString()));
        }
        printState(controller);
    }

    private static void power(DefaultPoolController controller, String[] parts, boolean on) {
        if (parts.length < 2) {
            print("Usage: " + (on ? "on" : "off") + " <deviceId>");
            return;
        }
        String id = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        Device device = requireDevice(controller, id);
        if (!(device instanceof Switchable switchable)) {
            print(id + " is not switchable");
            return;
        }
        mutate(controller, id, "power", () -> switchableState(controller, id), on ? "ON" : "OFF",
                on ? Commands.turnOn(switchable) : Commands.turnOff(switchable), (on ? "on " : "off ") + id);
    }

    private static void setpoint(DefaultPoolController controller, String[] parts) {
        if (parts.length < 3) {
            print("Usage: setpoint <deviceId> <degrees>");
            return;
        }
        String id = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length - 1));
        Device device = requireDevice(controller, id);
        if (!(device instanceof TemperatureSettable settable)) {
            print(id + " has no setpoint");
            return;
        }
        double degrees = Double.parseDouble(parts[parts.length - 1]);
        TemperatureUnit unit = controller.thermal().unit();
        Temperature target = unit == TemperatureUnit.CELSIUS ? Temperature.celsius(degrees)
                : Temperature.fahrenheit(degrees);
        mutate(controller, id, "setpoint", () -> setpointValue(controller, id), Double.toString(target.value()),
                Commands.setpoint(settable, target), "setpoint " + id + " " + target.value());
    }

    private static void swg(DefaultPoolController controller, String[] parts) {
        if (parts.length < 2) {
            print("Usage: swg <percent>");
            return;
        }
        Optional<Chlorinator> chlorinator = controller.chlorinator();
        if (chlorinator.isEmpty()) {
            print("No chlorinator present");
            return;
        }
        int percent = Integer.parseInt(parts[1]);
        String id = chlorinator.get().id().value();
        mutate(controller, id, "swg-output", () -> swgOutput(controller), percent + "%",
                Commands.chlorinate(chlorinator.get(), percent), "swg " + percent + "%");
    }

    private static void color(DefaultPoolController controller, String[] parts) {
        if (parts.length < 3) {
            print("Usage: color <deviceId> <mode name...>");
            return;
        }
        // Both the device id and the mode name can be multi-word, so resolve the device by the LONGEST leading token
        // run
        // that names a known color light; the remaining tokens are the mode name.
        String rest = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        ColorLight match = null;
        for (Device candidate : controller.devices()) {
            if (candidate instanceof ColorLight cl) {
                String candidateId = cl.id().value();
                if (rest.regionMatches(true, 0, candidateId + " ", 0, candidateId.length() + 1)
                        && (match == null || candidateId.length() > match.id().value().length())) {
                    match = cl;
                }
            }
        }
        if (match == null) {
            print("No color light prefix found in '" + rest + "' (use 'devices' to list)");
            return;
        }
        ColorLight light = match;
        String id = light.id().value();
        String mode = rest.substring(id.length()).trim();
        mutate(controller, id, "color-mode", () -> colorMode(controller, id), mode, Commands.color(light, mode),
                "color " + id + " " + mode);
    }

    private static void scenes(DefaultPoolController controller, ClientFacade facade) {
        print("> refreshing OneTouch scenes (navigating the OneTouch page) ...");
        try {
            facade.refreshScenes().get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            print("  refresh failed: " + (cause.getMessage() != null ? cause.getMessage() : cause.toString()));
        }
        for (Device device : controller.devices()) {
            if (device instanceof org.openhab.binding.aqualinkrs.internal.client.device.VirtualButton scene) {
                print(String.format("  %-16s SCENE  %s", scene.id().value(),
                        scene.power() == PowerState.ON ? "ON" : "OFF"));
            }
        }
    }

    private static void onetouchpage(ClientFacade facade) {
        print("> navigating to OneTouch (scenes) page ...");
        try {
            print(facade.describeOneTouchPage().get(20, TimeUnit.SECONDS));
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String msg = cause.getMessage();
            print("  failed: " + (msg != null ? msg : cause.toString()));
        }
    }

    private static void devpages(ClientFacade facade) {
        print("> walking Devices pages ...");
        try {
            print(facade.describeDevicePages(5).get(40, TimeUnit.SECONDS));
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String msg = cause.getMessage();
            print("  failed: " + (msg != null ? msg : cause.toString()));
        }
    }

    private static void colorpage(DefaultPoolController controller, ClientFacade facade, String[] parts) {
        if (parts.length < 2) {
            print("Usage: colorpage <deviceId>   (navigates to the light's colour page and dumps the real mode list)");
            return;
        }
        String id = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length));
        Device device = requireDevice(controller, id);
        if (!(device instanceof ColorLight)) {
            print(id + " is not a color light");
            return;
        }
        print("> navigating to colour page for '" + id + "' (this transiently toggles the light) ...");
        try {
            String dump = facade.describeColorPage(id).get(30, TimeUnit.SECONDS);
            print(dump);
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String msg = cause.getMessage();
            print("  failed: " + (msg != null ? msg : cause.toString()));
        }
    }

    private static void rpm(DefaultPoolController controller, String[] parts) {
        if (parts.length < 3) {
            print("Usage: rpm <deviceId> <rpm>");
            return;
        }
        String id = String.join(" ", java.util.Arrays.copyOfRange(parts, 1, parts.length - 1));
        String value = parts[parts.length - 1];
        Device device = requireDevice(controller, id);
        if (!(device instanceof VariableSpeedPump pump)) {
            print(id + " is not a variable-speed pump");
            return;
        }
        mutate(controller, id, "rpm", () -> rpmValue(controller, id), value,
                Commands.rpm(pump, Integer.parseInt(value)), "rpm " + id + " " + value);
    }

    // ---- mutation logging
    // --------------------------------------------------------------------------------------------

    /**
     * A visual record around an actuating command: reads and prints the device's current value (a distinctive
     * {@code *** MUTATE ...} line), submits the command, then re-reads and prints the observed value (a
     * {@code *** RESULT ...} line) with SUCCESS / FAILED, so every state-changing operation stands out in the log. The
     * underlying {@link #submit} still prints its own {@code > ...} / {@code done} event lines.
     */
    private static void mutate(DefaultPoolController controller, String deviceId, String field, FieldReader before,
            String requested, PanelCommand<?> command, String label) {
        String previous = before.read();
        print(String.format(Locale.ROOT, "*** MUTATE %s %s: %s -> %s (requested) ***", deviceId, field, previous,
                requested));
        boolean ok = submit(controller, command, label);
        // The panel reflects a change in its next status re-stream, a beat after the command is acknowledged; settle
        // briefly so the after-read is the post-change state rather than a stale snapshot.
        try {
            Thread.sleep(4000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String now = before.read();
        print(String.format(Locale.ROOT, "*** RESULT %s %s now: %s (was %s) -- %s ***", deviceId, field, now, previous,
                ok ? "SUCCESS" : "FAILED"));
    }

    /** Reads a device field's current value for the before / after snapshot; {@code "?"} when unavailable. */
    @FunctionalInterface
    private interface FieldReader {
        String read();
    }

    private static String switchableState(DefaultPoolController controller, String id) {
        Device device = findDevice(controller, id);
        return device instanceof Switchable s ? s.indicator().toString() : "?";
    }

    private static String setpointValue(DefaultPoolController controller, String id) {
        Device device = findDevice(controller, id);
        return device instanceof TemperatureSettable t ? fmt(t.setpoint().target()) : "?";
    }

    private static String swgOutput(DefaultPoolController controller) {
        Optional<Chlorinator> chlorinator = controller.chlorinator();
        return chlorinator.isPresent() ? chlorinator.get().output().value() + "%" : "?";
    }

    private static String colorMode(DefaultPoolController controller, String id) {
        Device device = findDevice(controller, id);
        if (device instanceof ColorLight light && light.currentMode().isPresent()) {
            return light.currentMode().get().displayName();
        }
        return "?";
    }

    private static String rpmValue(DefaultPoolController controller, String id) {
        Device device = findDevice(controller, id);
        if (device instanceof VariableSpeedPump pump && pump.rpm().isPresent()) {
            return Integer.toString(pump.rpm().get().value());
        }
        return "?";
    }

    private static void synctime(DefaultPoolController controller) {
        Instant now = Instant.now();
        String before = controller.systemStatus().panelTime().map(Instant::toString).orElse("?");
        print(String.format(Locale.ROOT, "*** MUTATE panel clock: %s -> %s (requested) ***", before, now));
        boolean ok = submit(controller, Commands.syncClock(now), "sync clock");
        String after = controller.systemStatus().panelTime().map(Instant::toString).orElse("?");
        print(String.format(Locale.ROOT, "*** RESULT panel clock now: %s (was %s) -- %s ***", after, before,
                ok ? "SUCCESS" : "FAILED"));
    }

    private static @Nullable Device findDevice(DefaultPoolController controller, String id) {
        for (Device device : controller.devices()) {
            if (device.id().value().equalsIgnoreCase(id)) {
                return device;
            }
        }
        return null;
    }

    private static Device requireDevice(DefaultPoolController controller, String id) {
        for (Device device : controller.devices()) {
            if (device.id().value().equalsIgnoreCase(id)) {
                return device;
            }
        }
        throw new IllegalArgumentException("No device with id '" + id + "' (use 'devices' to list)");
    }

    private static boolean submit(DefaultPoolController controller, PanelCommand<?> command, String label) {
        print("> " + label + " ...");
        CompletableFuture<?> future = controller.submit(command);
        try {
            Object result = future.get(40, TimeUnit.SECONDS);
            print("  done: " + result);
            return true;
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            print("  failed: " + cause);
            return false;
        }
    }

    private static void printState(DefaultPoolController controller) {
        print("online=" + controller.isOnline() + " model=" + controller.model());
        Thermal thermal = controller.thermal();
        print("thermal: pool=" + fmt(thermal.poolTemp()) + " spa=" + fmt(thermal.spaTemp()) + " air="
                + fmt(thermal.airTemp()) + " (" + thermal.unit() + ")");
        print("system: " + controller.systemStatus());
        printDevices(controller);
    }

    private static void printDevices(DefaultPoolController controller) {
        if (controller.devices().isEmpty()) {
            print("(no devices decoded yet - waiting for panel traffic)");
            return;
        }
        for (Device device : controller.devices()) {
            print(String.format(Locale.ROOT, "  %-14s %-18s %s", device.id().value(), device.kind(), describe(device)));
        }
    }

    private static String describe(Device device) {
        StringBuilder sb = new StringBuilder();
        if (device instanceof Switchable s) {
            sb.append(s.indicator());
        }
        if (device instanceof TemperatureSettable t) {
            sb.append(" set=").append(fmt(t.setpoint().target()));
        }
        if (device instanceof Chlorinator c) {
            sb.append(" out=").append(c.output().value()).append("% salt=").append(c.salinity().ppm()).append(" ")
                    .append(c.status());
        }
        if (device instanceof VariableSpeedPump p) {
            sb.append(" rpm=").append(p.rpm().map(r -> Integer.toString(r.value())).orElse("-")).append(" ")
                    .append(p.status());
        }
        if (device instanceof ColorLight l) {
            sb.append(" mode=").append(l.currentMode().map(m -> m.displayName()).orElse("-"));
        }
        return sb.toString().trim();
    }

    private static String fmt(Temperature t) {
        return t.isKnown() ? String.valueOf(t.value()) : "?";
    }

    private static void printEvent(PanelEvent event) {
        if (event instanceof DeviceStateChanged d) {
            print("[evt] " + d.deviceId().value() + " changed " + d.changedFields());
        } else {
            print("[evt] " + event);
        }
    }

    /** Parses an optional {@code id=0xNN} token (the single bus address to emulate), else AUTO. */
    private static int parseEmulatedAddress(String[] args) {
        for (String arg : args) {
            String lower = arg.toLowerCase(Locale.ROOT);
            if (lower.startsWith("id=")) {
                String value = lower.substring(3);
                try {
                    return value.startsWith("0x") ? Integer.parseInt(value.substring(2), 16)
                            : Integer.parseInt(value, 16);
                } catch (NumberFormatException e) {
                    print("Ignoring invalid id: " + arg);
                }
            }
        }
        return ClientSettings.AUTO_ADDRESS;
    }

    private static InterfaceKind parseInterface(String name) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "onetouch":
                return InterfaceKind.THREE_BUTTON;
            case "iaqtouch":
            case "touch":
                return InterfaceKind.TOUCHSCREEN;
            case "pda":
                return InterfaceKind.HANDHELD;
            default:
                return InterfaceKind.KEYPAD;
        }
    }

    private static EnumSet<DeviceReadFlag> parseReadFlags(String spec) {
        String s = spec.toLowerCase(Locale.ROOT);
        if ("none".equals(s)) {
            return EnumSet.noneOf(DeviceReadFlag.class);
        }
        if ("all".equals(s)) {
            return EnumSet.allOf(DeviceReadFlag.class);
        }
        EnumSet<DeviceReadFlag> flags = EnumSet.noneOf(DeviceReadFlag.class);
        for (String token : s.split(",")) {
            switch (token.trim()) {
                case "chlorinator":
                case "swg":
                    flags.add(DeviceReadFlag.CHLORINATOR);
                    break;
                case "pumps":
                    flags.add(DeviceReadFlag.JANDY_PUMP);
                    flags.add(DeviceReadFlag.PENTAIR_PUMP);
                    break;
                case "heaters":
                    flags.add(DeviceReadFlag.JXI_HEATER);
                    flags.add(DeviceReadFlag.LX_HEATER);
                    flags.add(DeviceReadFlag.HEAT_PUMP);
                    break;
                case "chemistry":
                    flags.add(DeviceReadFlag.CHEM_FEEDER);
                    flags.add(DeviceReadFlag.CHEM_ANALYZER);
                    break;
                case "lights":
                    flags.add(DeviceReadFlag.INFINITE_LIGHT);
                    break;
                default:
                    break;
            }
        }
        return flags;
    }

    private static void printHelp() {
        print("Commands:");
        print("  state                 show full decoded state");
        print("  devices               list decoded devices and ids");
        print("  setpoints             query heater setpoints from the panel (drives the menu)");
        print("  on <id> | off <id>    toggle a switchable device");
        print("  setpoint <id> <deg>   set a heater/thermostat setpoint");
        print("  swg <percent>         set chlorinator output");
        print("  color <id> <mode>     set a color light mode");
        print("  colorpage <id>        navigate to a light's colour page and dump the real mode list");
        print("  rpm <id> <value>      set a variable-speed pump rpm");
        print("  scenes                refresh + list OneTouch scenes (macros)");
        print("  on <scene> | off <scene>   run/cancel a OneTouch scene");
        print("  synctime              set the panel clock to now");
        print("  quit                  exit");
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x ", b & 0xff));
        }
        return sb.toString().trim();
    }

    private static void print(@Nullable Object message) {
        System.out.println(message);
    }
}
