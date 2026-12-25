package com.goodbird.player2npc.companion.onboarding;

import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.check;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.equal;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.text;

import com.goodbird.player2npc.companion.OwnerCharacterStoragePaths;
import com.player2.playerengine.agentic.elliegps.EllieGPSMigrationAtomicFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** Every row of the plan's record table that is about the file itself. The rows about failed saves in a session are
 * in {@link OnboardingServiceSelfTest}. */
public final class OnboardingStorageSelfTest {
    private static final OnboardingStorage STORAGE =
            new OnboardingStorage(EllieGPSMigrationAtomicFiles.productionWriter());

    private OnboardingStorageSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("onboarding-storage");
        Path file = OwnerCharacterStoragePaths.onboardingFile(root, UUID.fromString("00000000-0000-0000-0000-00000000000a"));
        OnboardingTestSupport.Cases cases = new OnboardingTestSupport.Cases("onboardingStorageSelfTest");
        try {
            cases.run("path", () -> equal(
                    "player2npc/persistentdata/owners/00000000-0000-0000-0000-00000000000a/onboarding.json",
                    root.relativize(file).toString().replace('\\', '/'), "record file"));
            cases.run("no file", () -> {
                loads(file, 1, false, false, false);
                check(!Files.exists(file.getParent()), "reading creates nothing");
            });
            Files.createDirectories(file.getParent());

            usable(cases, file, "a full record", text(3, false, true), 3, false, true);
            usable(cases, file, "finished", text(6, true, true), 6, true, true);
            usable(cases, file, "finished is no boolean", "{\"page\":4,\"finished\":\"true\"}", 4, false, false);
            usable(cases, file, "page missing", "{\"schemaVersion\":1,\"finished\":false}", 1, false, false);
            for (String page : List.of("0", "6", "-1", "2.5", "\"3\"", "null", "[3]", "99999999999999999999")) {
                usable(cases, file, "page " + page, "{\"schemaVersion\":1,\"page\":" + page
                        + ",\"finished\":false,\"protectionUsed\":false}", 1, false, false);
            }
            for (int page = 1; page <= 5; page++) {
                // The guide with five pages wrote no name; its last page is the last page still.
                usable(cases, file, "page " + page + " of five", "{\"schemaVersion\":1,\"page\":" + page
                        + ",\"finished\":false,\"protectionUsed\":true}", page == 5 ? 6 : page, false, true);
            }
            usable(cases, file, "page 5 of five, finished",
                    "{\"schemaVersion\":1,\"page\":5,\"finished\":true,\"protectionUsed\":true}", 6, true, true);
            usable(cases, file, "the name decides, not the number",
                    "{\"schemaVersion\":1,\"page\":2,\"pageName\":\"help\"}", 6, false, false);
            usable(cases, file, "a name without a number",
                    "{\"schemaVersion\":1,\"pageName\":\"limits\"}", 5, false, false);
            usable(cases, file, "a newer version's page",
                    "{\"schemaVersion\":1,\"page\":4,\"pageName\":\"weather\"}", 4, false, false);
            usable(cases, file, "a newer version's page with a number of its own",
                    "{\"schemaVersion\":1,\"page\":7,\"pageName\":\"weather\",\"finished\":true}", 1, true, false);
            usable(cases, file, "a name that is no text",
                    "{\"schemaVersion\":1,\"page\":5,\"pageName\":5}", 6, false, false);
            usable(cases, file, "mark missing", "{\"schemaVersion\":1,\"page\":2}", 2, false, false);
            usable(cases, file, "mark false", text(2, false, false), 2, false, false);
            for (String mark : List.of("true", "null", "0", "\"false\"", "{}", "[]")) {
                usable(cases, file, "mark " + mark, "{\"schemaVersion\":1,\"page\":2,\"protectionUsed\":" + mark + "}",
                        2, false, true);
            }

            for (String broken : List.of("", " ", "{", "page 3", "{page:3}", "[]", "3", "null", "\"text\"",
                    text(3, false, false) + "x", text(3, false, false) + text(3, false, false),
                    text(3, false, false).replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                    text(3, true, false).replace("\"schemaVersion\":1", "\"schemaVersion\":99999999999999"),
                    text(3, true, false).replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""))) {
                cases.run("not usable: " + broken, () -> {
                    Files.writeString(file, broken);
                    loads(file, 1, false, true, true);
                });
            }
            cases.run("4 KB is read, one byte more is not", () -> {
                String record = text(3, false, false);
                Files.writeString(file, record + " ".repeat(OnboardingStorage.MAX_BYTES - record.length()));
                equal(4096L, Files.size(file), "size");
                loads(file, 3, false, false, false);
                Files.writeString(file, record + " ".repeat(4097 - record.length()));
                loads(file, 1, false, true, true);
            });
            cases.run("unreadable", () -> {
                Files.delete(file);
                Files.createDirectory(file);
                loads(file, 1, false, true, true);
                Files.delete(file);
            });

            cases.run("every write has all five fields", () -> {
                STORAGE.save(file, OnboardingRecord.missing().withPage(3).withProtectionUsed());
                equal("{\"schemaVersion\":1,\"page\":3,\"pageName\":\"companions\",\"finished\":false,"
                                + "\"protectionUsed\":true}",
                        Files.readString(file), "file");
                STORAGE.save(file, OnboardingRecord.missing());
                equal("{\"schemaVersion\":1,\"page\":1,\"pageName\":\"connect\",\"finished\":false,"
                                + "\"protectionUsed\":false}",
                        Files.readString(file), "file");
                STORAGE.save(file, OnboardingRecord.missing().withPage(6).withFinished().withProtectionUsed());
                loads(file, 6, true, true, false);
            });
            cases.run("saving replaces a damaged file and keeps no copy", () -> {
                Files.writeString(file, "{broken");
                STORAGE.save(file, STORAGE.load(file).record().withPage(2));
                equal(text(2, false, true), Files.readString(file), "file");
                try (Stream<Path> files = Files.list(file.getParent())) {
                    equal(List.of(file), files.toList(), "files in the folder");
                }
            });
            cases.run("no change takes the mark away", () -> {
                OnboardingRecord marked = OnboardingRecord.missing().withProtectionUsed();
                check(marked.withPage(4).protectionUsed() && marked.withFinished().protectionUsed()
                        && marked.withProtectionUsed().protectionUsed(), "the mark stays");
            });
            cases.run("a failed write is reported and leaves the old file", () -> {
                STORAGE.save(file, OnboardingRecord.missing().withPage(2));
                OnboardingStorage failing = new OnboardingStorage((target, bytes) -> {
                    throw new IOException("disk full");
                });
                boolean thrown = false;
                try {
                    failing.save(file, OnboardingRecord.missing().withPage(3));
                } catch (IOException expected) {
                    thrown = true;
                }
                check(thrown, "the failure reaches the caller");
                loads(file, 2, false, false, false);
            });
        } finally {
            OnboardingTestSupport.delete(root);
        }
        cases.finish();
    }

    private static void usable(OnboardingTestSupport.Cases cases, Path file, String title, String text, int page,
                               boolean finished, boolean mark) {
        cases.run(title, () -> {
            Files.writeString(file, text);
            loads(file, page, finished, mark, false);
        });
    }

    private static void loads(Path file, int page, boolean finished, boolean mark, boolean problem) {
        OnboardingStorage.Loaded loaded = STORAGE.load(file);
        equal(new OnboardingRecord(page, finished, mark), loaded.record(), "record");
        equal(problem, loaded.problem() != null, "a problem to log (" + loaded.problem() + ")");
    }
}
