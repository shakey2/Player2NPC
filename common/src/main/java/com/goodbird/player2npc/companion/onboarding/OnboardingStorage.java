package com.goodbird.player2npc.companion.onboarding;

import com.player2.playerengine.agentic.elliegps.EllieGPSMigrationAtomicFiles;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Objects;

/** Reads and writes one player's {@code onboarding.json}. */
final class OnboardingStorage {
    static final int MAX_BYTES = 4 * 1024;

    /**
     * @param problem why the file couldn't be used, or null. A missing file is no problem.
     */
    record Loaded(OnboardingRecord record, String problem) {
    }

    private final EllieGPSMigrationAtomicFiles.Writer writer;

    /** @param writer replaces the file in one step, so a crash leaves the old or the new one */
    OnboardingStorage(EllieGPSMigrationAtomicFiles.Writer writer) {
        this.writer = Objects.requireNonNull(writer, "writer");
    }

    Loaded load(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IOException("larger than " + MAX_BYTES + " bytes");
            }
            return new Loaded(OnboardingRecord.parse(bytes), null);
        } catch (NoSuchFileException missing) {
            return new Loaded(OnboardingRecord.missing(), null);
        } catch (IOException | RuntimeException unreadable) {
            return new Loaded(OnboardingRecord.unreadable(), String.valueOf(unreadable.getMessage()));
        }
    }

    void save(Path file, OnboardingRecord record) throws IOException {
        writer.write(file, record.toBytes());
    }
}
