package com.goodbird.player2npc.companion;

/** Pure activity-gate latch checks that do not construct a manager or a server. */
public final class CompanionActivityGateSelfTest {
    private CompanionActivityGateSelfTest() {
    }

    public static void run() {
        require(CompanionActivityGate.isQuiescent(CompanionActivityGate.Decision.OWNER_OFFLINE),
                "offline owner is quiescent");
        require(CompanionActivityGate.isQuiescent(CompanionActivityGate.Decision.MANUAL_DISCONNECTED),
                "manual barrier is quiescent");
        require(!CompanionActivityGate.isQuiescent(CompanionActivityGate.Decision.ACTIVE),
                "active owner is not quiescent");
        require(CompanionActivityGate.decideOnline(true)
                        == CompanionActivityGate.Decision.MANUAL_DISCONNECTED,
                "online manual barrier is quiescent");
        require(CompanionActivityGate.decideOnline(false)
                        == CompanionActivityGate.Decision.ACTIVE,
                "online active owner resumes");
    }

    public static void main(String[] args) {
        run();
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
