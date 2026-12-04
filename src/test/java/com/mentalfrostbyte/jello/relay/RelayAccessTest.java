package com.mentalfrostbyte.jello.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.command.CommandContext;
import com.mentalfrostbyte.jello.command.CommandManager;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.module.impl.misc.Relay;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.handshake.HandshakeProtocols;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Which devices may take over a session, through the embedded relay and the injected agent. */
class RelayAccessTest {

    private static final String HOST = "192.168.1.5";
    private static final String OTHER = "192.168.1.9";

    @BeforeAll
    static void initVersion() {
        SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach
    void stopSharedProxy() {
        RelayCoordinator.get().stopProxy();
    }

    @Test
    void thisMachineIsRecognisedByLoopbackOrItsOwnAddress() {
        assertTrue(RelayAccess.isSameMachine(address("127.0.0.1"), address("127.0.0.1")));
        assertTrue(RelayAccess.isSameMachine(address("::1"), address("::1")));
        // Joining the LAN list entry of one's own relay: not loopback, but the very address connected to.
        assertTrue(RelayAccess.isSameMachine(address(HOST), address(HOST)));

        assertFalse(RelayAccess.isSameMachine(address(OTHER), address(HOST)));
        assertFalse(RelayAccess.isSameMachine(null, address(HOST)));
        assertFalse(RelayAccess.isSameMachine(InetSocketAddress.createUnresolved("somewhere", 1), address(HOST)));
    }

    @Test
    void anotherDeviceWaitsUntilTheHostAllowsIt() {
        RelayAccess access = new RelayAccess();
        assertEquals(RelayAccess.Verdict.ADMITTED, access.check(address("127.0.0.1"), address("127.0.0.1"), "Me", 0L));
        assertTrue(access.pending().isEmpty());

        assertEquals(RelayAccess.Verdict.ASK_HOST, access.check(address(OTHER), address(HOST), "Bob", 0L));
        assertEquals(RelayAccess.Verdict.STILL_WAITING, access.check(address(OTHER), address(HOST), "Bob", 1_000L));
        assertEquals(RelayAccess.Verdict.ASK_HOST,
            access.check(address(OTHER), address(HOST), "Bob", RelayAccess.REMIND_MILLIS));
        assertEquals(List.of(new RelayAccess.Request(OTHER, "Bob")), access.pending());

        assertEquals(OTHER, access.allow(null));
        assertTrue(access.pending().isEmpty());
        assertEquals(List.of(OTHER), access.allowed());
        assertEquals(RelayAccess.Verdict.ADMITTED, access.check(address(OTHER), address(HOST), "Bob", 2_000L));

        assertTrue(access.deny(OTHER));
        assertFalse(access.deny(OTHER));
        assertEquals(RelayAccess.Verdict.ASK_HOST, access.check(address(OTHER), address(HOST), "Bob", 3_000L));

        access.clear();
        assertTrue(access.pending().isEmpty());
        assertTrue(access.allowed().isEmpty());
    }

    @Test
    void allowingWithoutAnAddressNeedsExactlyOneWaitingDevice() {
        RelayAccess access = new RelayAccess();
        assertNull(access.allow(null));
        access.check(address(OTHER), address(HOST), "Bob", 0L);
        access.check(address("192.168.1.10"), address(HOST), "Eve", 0L);
        assertNull(access.allow(null));
        assertNull(access.allow("not-an-address"));
        assertTrue(access.allowed().isEmpty());
        assertEquals("192.168.1.10", access.allow("192.168.1.10"));
        assertEquals(OTHER, access.allow(null));
    }

    @Test
    void waitingDevicesAreBoundedAndTheirClaimedNamesAreCleaned() {
        RelayAccess access = new RelayAccess();
        for (int i = 1; i <= RelayAccess.PENDING_MAX + 3; i++) {
            access.check(address("10.0.0." + i), address(HOST), "P" + i, 0L);
        }
        assertEquals(RelayAccess.PENDING_MAX, access.pending().size());
        assertEquals("10.0.0.4", access.pending().getFirst().address());

        assertEquals("aEvil_name", RelayAccess.displayName("§aEvil_\nname"));
        assertEquals("abcdefghijklmnop", RelayAccess.displayName("abcdefghijklmnopqrstuvwxyz"));
        assertEquals("?", RelayAccess.displayName("§§"));
        assertEquals("?", RelayAccess.displayName(null));
    }

    @Test
    void loginIsRefusedForAnUnapprovedDeviceAndPassesForThisMachineOrAnAllowedOne() {
        RelayCoordinator coordinator = RelayCoordinator.get();
        assertTrue(coordinator.startProxy(0, false));

        assertTrue(loginRefusal(coordinator, OTHER, HOST).contains("has not allowed this device"));
        assertEquals(List.of(new RelayAccess.Request(OTHER, "Tester")), coordinator.pendingControllers());

        // Past the gate: with no game running the next check is what refuses.
        assertTrue(loginRefusal(coordinator, "127.0.0.1", "127.0.0.1").contains("not currently in a world"));
        assertTrue(loginRefusal(coordinator, HOST, HOST).contains("not currently in a world"));

        assertEquals(OTHER, coordinator.allowController(null));
        assertTrue(loginRefusal(coordinator, OTHER, HOST).contains("not currently in a world"));

        // Permissions last only as long as the proxy.
        coordinator.stopProxy();
        assertTrue(coordinator.allowedControllers().isEmpty());
        assertNull(coordinator.allowController(OTHER));
    }

    @Test
    void loginAcknowledgedWithoutAnAcceptedHelloIsDropped() {
        RelayCoordinator coordinator = RelayCoordinator.get();
        for (String remote : new String[]{"127.0.0.1", OTHER}) {
            RelayProxySession session = new RelayProxySession(coordinator);
            EmbeddedChannel wire = wire(session, remote, HOST);
            try {
                wire.writeInbound(handshake());
                wire.writeInbound(RelayPacketIds.encodePacket(
                    LoginProtocols.SERVERBOUND, ServerboundLoginAcknowledgedPacket.INSTANCE));
                wire.runPendingTasks();

                assertEquals(RelayProxySession.Phase.CLOSED, session.phase());
                assertFalse(wire.isOpen());
                assertNull(wire.readOutbound(), "No configuration data may be sent to a connection that never logged in");
                assertFalse(coordinator.isControllerConnected());
            } finally {
                wire.finishAndReleaseAll();
            }
        }
    }

    @Test
    void denyingTheActiveControllerDisconnectsIt() {
        RelayCoordinator coordinator = RelayCoordinator.get();
        assertTrue(coordinator.startProxy(0, false));
        coordinator.screenController(address(OTHER), address(HOST), "Bob");
        assertEquals(OTHER, coordinator.allowController(OTHER));

        RelayProxySession session = new RelayProxySession(coordinator);
        EmbeddedChannel wire = wire(session, OTHER, HOST);
        try {
            wire.writeInbound(handshake());
            assertTrue(coordinator.tryClaimSession(session, "Bob"));
            assertTrue(coordinator.isControllerConnected());

            assertTrue(coordinator.denyController(OTHER));
            wire.runPendingTasks();

            assertFalse(coordinator.isControllerConnected());
            assertFalse(wire.isOpen());
            assertNotNull(coordinator.screenController(address(OTHER), address(HOST), "Bob"));
        } finally {
            wire.finishAndReleaseAll();
        }
    }

    @Test
    void relayCommandAllowsAndDeniesDevices(@TempDir final Path tempDir) {
        CommandManager commands = new CommandManager();
        commands.registerDefaults();
        ModuleManager modules = new ModuleManager();
        Relay relay = new Relay();
        modules.register(relay);
        assertFalse(relay.isAllowLan(), "Other devices are shut out until the user turns LAN on");

        List<String> output = new ArrayList<>();
        CommandContext ctx = new CommandContext(modules, commands, tempDir.resolve("profiles"), output::add, () -> {
        });
        RelayCoordinator coordinator = RelayCoordinator.get();

        commands.interceptChat(".relay allow", ctx);
        assertTrue(output.getLast().contains("not running"));

        assertTrue(coordinator.startProxy(0, false));
        commands.interceptChat(".relay allow", ctx);
        assertTrue(output.getLast().contains("No device is waiting"));

        coordinator.screenController(address(OTHER), address(HOST), "Bob");
        assertEquals(List.of(OTHER), commands.complete(".relay allow 192", ctx));
        commands.interceptChat(".relay allow nonsense", ctx);
        assertTrue(output.getLast().contains("Not an IP address"));
        commands.interceptChat(".relay allow", ctx);
        assertTrue(output.getLast().contains(OTHER));
        assertNull(coordinator.screenController(address(OTHER), address(HOST), "Bob"));

        relay.setEnabled(true);
        try {
            output.clear();
            commands.interceptChat(".relay status", ctx);
            assertTrue(output.stream().anyMatch(line -> line.contains("Allowed devices") && line.contains(OTHER)));

            commands.interceptChat(".relay deny " + OTHER, ctx);
            assertTrue(output.getLast().contains("Denied"));
            commands.interceptChat(".relay deny 8.8.8.8", ctx);
            assertTrue(output.getLast().contains("neither allowed nor waiting"));
        } finally {
            relay.setEnabled(false);
        }

        commands.interceptChat(".relay inject 1 25577 not.an.address", ctx);
        assertTrue(output.getLast().contains("Not an IP address: not.an.address"));
    }

    @Test
    void agentArgumentsCarryOnlyLiteralAddresses() {
        assertEquals("port=25577", RelayJvmInjector.agentArguments(25577, List.of()));
        assertEquals("port=25577,allow=192.168.1.9;10.0.0.2",
            RelayJvmInjector.agentArguments(25577, List.of(OTHER, " 10.0.0.2 ")));
        assertThrows(IllegalArgumentException.class,
            () -> RelayJvmInjector.agentArguments(25577, List.of("1.2.3.4,port=1")));
    }

    @Test
    void injectedProxyAdmitsThisMachineAndListedAddressesOnly() throws Exception {
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{RelayAgentBuilder.ensureAgentJar().toUri().toURL()},
                RelayAccessTest.class.getClassLoader())) {
            Class<?> server = Class.forName("com.mcrelay.agent.proxy.ProxyServer", true, loader);
            Method admits = server.getMethod("admits", SocketAddress.class, SocketAddress.class, String.class);

            assertEquals(true, admits.invoke(null, address("127.0.0.1"), address("127.0.0.1"), ""));
            assertEquals(true, admits.invoke(null, address(HOST), address(HOST), ""));
            assertEquals(false, admits.invoke(null, address(OTHER), address(HOST), ""));
            assertEquals(false, admits.invoke(null, address(OTHER), address(HOST), null));
            assertEquals(false, admits.invoke(null, address(OTHER), address(HOST), "10.0.0.2"));
            assertEquals(true, admits.invoke(null, address(OTHER), address(HOST), "10.0.0.2;" + OTHER));
            assertEquals(false, admits.invoke(null, null, address(HOST), OTHER));
        }
    }

    private static InetSocketAddress address(final String ip) {
        return new InetSocketAddress(ip, 25577);
    }

    private static EmbeddedChannel wire(final RelayProxySession session, final String remote, final String local) {
        return new EmbeddedChannel(session) {
            @Override
            protected SocketAddress remoteAddress0() {
                return new InetSocketAddress(remote, 50000);
            }

            @Override
            protected SocketAddress localAddress0() {
                return new InetSocketAddress(local, 25577);
            }
        };
    }

    private static ByteBuf handshake() {
        return RelayPacketIds.encodePacket(HandshakeProtocols.SERVERBOUND, new ClientIntentionPacket(
            SharedConstants.getCurrentVersion().protocolVersion(), "relay", 25577, ClientIntent.LOGIN));
    }

    /** Logs in as far as Login Start from {@code remote} and returns the reason the relay gave for refusing. */
    private static String loginRefusal(final RelayCoordinator coordinator, final String remote, final String local) {
        EmbeddedChannel wire = wire(new RelayProxySession(coordinator), remote, local);
        try {
            wire.writeInbound(handshake());
            wire.writeInbound(RelayPacketIds.encodePacket(
                LoginProtocols.SERVERBOUND, new ServerboundHelloPacket("Tester", new UUID(0L, 1L))));
            wire.runPendingTasks();
            ByteBuf reply = wire.readOutbound();
            assertNotNull(reply);
            try {
                Object packet = LoginProtocols.CLIENTBOUND.codec().decode(reply);
                Component reason = ((ClientboundLoginDisconnectPacket) packet).reason();
                return reason.getString();
            } finally {
                reply.release();
            }
        } finally {
            wire.finishAndReleaseAll();
        }
    }
}
