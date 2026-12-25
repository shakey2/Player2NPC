package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.goodbird.player2npc.network.GuiUpdatePacket;
import io.netty.buffer.Unpooled;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;

public final class OnboardingPacketSelfTest {
    public static void main(String[] args) {
        Map<String, String> fields = Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE, "3",
                OnboardingFields.PAGE_SAVED, "false", OnboardingFields.CHECKED_BY, "server",
                OnboardingFields.CONNECTION_STATE, "signing_in", OnboardingFields.SIGN_IN_LINK, "https://example.org/signin");
        var buffer = GuiSnapshotPacket.create(new Player2NpcGuiSnapshot(Player2NpcTab.GETTING_STARTED, fields));
        try {
            var packet = new GuiSnapshotPacket(buffer);
            check(packet.fields().equals(fields) && packet.tab() == Player2NpcTab.GETTING_STARTED, "all guide fields survive actual packet roundtrip");
        } finally { buffer.release(); }
        for (Map<String, String> old : java.util.List.of(Map.<String, String>of(), Map.of("state", "version_mismatch"))) {
            var flow = new OnboardingFlow(); flow.accept(old);
            check(!flow.canOpen(true, true, false, false) && !flow.next(true, false) && !flow.finish(0) && !flow.close(), "older server sends no guide actions");
        }
        FriendlyByteBuf mismatch = new FriendlyByteBuf(Unpooled.buffer());
        try {
            mismatch.writeVarInt(GuiProtocol.GUI_PROTOCOL_VERSION + 1);
            var packet = new GuiSnapshotPacket(mismatch);
            check(packet.tab() == Player2NpcTab.UNKNOWN && "version_mismatch".equals(packet.fields().get("state"))
                    && !packet.fields().containsKey(OnboardingFields.DUE), "mismatched protocol never offers guide");
        } finally { mismatch.release(); }
        for (String action : java.util.List.of(OnboardingFields.OPENED, OnboardingFields.PAGE, OnboardingFields.CLOSED, OnboardingFields.FINISH)) {
            var write = OnboardingClient.pagePacket(RegistryAccess.EMPTY, action, 6);
            var copy = new FriendlyByteBuf(Unpooled.buffer());
            try {
                new GuiUpdatePacket(write).write(copy);
                check(copy.readVarInt() == GuiProtocol.GUI_PROTOCOL_VERSION && copy.readVarInt() == Player2NpcTab.GETTING_STARTED.id()
                        && copy.readUtf().equals(action) && copy.readVarInt() == 0 && copy.readUtf().equals("6"), "page action uses server's text parser " + action);
            } finally { write.release(); copy.release(); }
        }
        for (int value : new int[]{0, 50, 999_999_999}) {
            var write = OnboardingClient.budgetPacket(RegistryAccess.EMPTY, OnboardingLimits.JOULES.id(), value);
            var copy = new FriendlyByteBuf(Unpooled.buffer());
            try {
                new GuiUpdatePacket(write).write(copy);
                check(copy.readVarInt() == GuiProtocol.GUI_PROTOCOL_VERSION && copy.readVarInt() == Player2NpcTab.BUDGET.id()
                        && copy.readUtf().equals("hardJoules") && copy.readVarInt() == value, "a limit travels as the Budget tab's number " + value);
            } finally { write.release(); copy.release(); }
        }
        System.out.println("onboardingPacketSelfTest: passed");
    }
}
