package com.goodbird.player2npc.network;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import io.netty.buffer.Unpooled;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;

/** Deterministic round trips for protocol-v5 default-state request/result fields. */
public final class GuiDefaultStatePacketSelfTest {
    private GuiDefaultStatePacketSelfTest() {
    }

    public static void main(String[] args) {
        runAll();
        System.out.println("GuiDefaultStatePacketSelfTest: all checks passed");
    }

    public static void runAll() {
        updateRequestRoundTripsAllCasFields();
        snapshotRoundTripsGenerationAndCorrelatedResult();
    }

    private static void updateRequestRoundTripsAllCasFields() {
        UUID actionId = UUID.fromString("00000000-0000-0000-0000-000000000301");
        GuiUpdatePacket encoded = new GuiUpdatePacket(
                Player2NpcTab.COMPANIONS,
                GuiProtocol.SET_DEFAULT_STATE,
                0,
                "",
                actionId,
                "safe-character",
                "FOLLOW_OWNER",
                42L);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        encoded.write(buffer);
        GuiUpdatePacket decoded = new GuiUpdatePacket(buffer);
        check(actionId.equals(decoded.actionId()), "action id");
        check("safe-character".equals(decoded.characterId()), "character id");
        check("FOLLOW_OWNER".equals(decoded.desiredState()), "desired state");
        check(decoded.expectedBehaviorRevision() == 42L, "expected revision");
    }

    private static void snapshotRoundTripsGenerationAndCorrelatedResult() {
        UUID actionId = UUID.fromString("00000000-0000-0000-0000-000000000302");
        Player2NpcGuiSnapshot.DefaultStateActionResult result =
                new Player2NpcGuiSnapshot.DefaultStateActionResult(
                        actionId, true, "HERO", 8L, "ACTIVE_HERO", "OK", 17L);
        Player2NpcGuiSnapshot snapshot = new Player2NpcGuiSnapshot(
                Player2NpcTab.COMPANIONS,
                Map.of("storedDesiredDefaultState.0", "HERO"),
                Map.of(),
                17L,
                result);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        new GuiSnapshotPacket(snapshot).write(buffer);
        GuiSnapshotPacket decoded = new GuiSnapshotPacket(buffer);
        check(decoded.version() == GuiProtocol.GUI_PROTOCOL_VERSION, "protocol version");
        check(decoded.snapshotGeneration() == 17L, "snapshot generation");
        Player2NpcGuiSnapshot.DefaultStateActionResult decodedResult =
                decoded.defaultStateActionResult();
        check(decodedResult != null && actionId.equals(decodedResult.actionId()), "result action id");
        check(decodedResult.accepted(), "accepted result");
        check(decodedResult.revision() == 8L, "result revision");
        check(decodedResult.snapshotGeneration() == 17L, "result generation");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Default-state packet self-test failed: " + message);
        }
    }
}
