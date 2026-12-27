package com.goodbird.player2npc.companion;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Server-free containment checks for stored-character list and recursive deletion. */
public final class CharacterStorageContainmentSelfTest {
    private CharacterStorageContainmentSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("player2npc-character-containment-");
        Path linkedOwnerDirectory = null;
        Path linkedCharacter = null;
        try {
            Path worldRoot = Files.createDirectories(temp.resolve("world"));
            Path owners = Files.createDirectories(OwnerCharacterStoragePaths.ownersRoot(worldRoot));
            Path externalOwner = Files.createDirectories(temp.resolve("external-owner"));
            Path ownerSentinel = externalOwner.resolve("sentinel.txt");
            Files.writeString(ownerSentinel, "owner-unchanged", StandardCharsets.UTF_8);
            UUID linkedOwner = UUID.randomUUID();
            linkedOwnerDirectory = owners.resolve(linkedOwner.toString());
            createDirectoryLink(linkedOwnerDirectory, externalOwner);

            check(CharacterStorageOperations
                            .listStoredCharacters(worldRoot, linkedOwner).isEmpty(),
                    "symlinked owner was listed");
            Path missingCharacter = linkedOwnerDirectory.resolve("nonexistent-character");
            checkDeletionRejected(worldRoot, missingCharacter,
                    "symlinked owner with missing character was accepted for deletion");
            check(Files.readString(ownerSentinel, StandardCharsets.UTF_8)
                            .equals("owner-unchanged"),
                    "external owner sentinel changed");
            check(!Files.exists(externalOwner.resolve("nonexistent-character")),
                    "missing character was created through symlinked owner");

            UUID realOwner = UUID.randomUUID();
            Path realOwnerDirectory = Files.createDirectories(owners.resolve(realOwner.toString()));
            Path externalCharacter = Files.createDirectories(temp.resolve("external-character"));
            Path characterSentinel = externalCharacter.resolve("sentinel.txt");
            Files.writeString(characterSentinel, "character-unchanged", StandardCharsets.UTF_8);
            linkedCharacter = realOwnerDirectory.resolve("linked-character");
            createDirectoryLink(linkedCharacter, externalCharacter);

            check(CharacterStorageOperations
                            .listStoredCharacters(worldRoot, realOwner).isEmpty(),
                    "final character symlink was listed");
            checkDeletionRejected(worldRoot, linkedCharacter,
                    "final character symlink was accepted for deletion");
            check(Files.readString(characterSentinel, StandardCharsets.UTF_8)
                            .equals("character-unchanged"),
                    "external character sentinel changed");
            System.out.println("CharacterStorageContainmentSelfTest: all checks passed");
        } finally {
            cleanupLinksThenTree(temp, linkedCharacter, linkedOwnerDirectory);
        }
    }

    private static void createDirectoryLink(Path link, Path target) throws IOException {
        IOException symlinkFailure;
        try {
            Files.createSymbolicLink(link, target);
            return;
        } catch (UnsupportedOperationException unsupported) {
            symlinkFailure = new IOException("Java directory symlinks are unsupported", unsupported);
        } catch (IOException unavailable) {
            symlinkFailure = unavailable;
        }

        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            throw new IOException("Could not create directory link for containment test",
                    symlinkFailure);
        }

        Process junction = new ProcessBuilder(
                "cmd.exe", "/d", "/c", "mklink", "/J",
                link.toAbsolutePath().toString(),
                target.toAbsolutePath().toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        boolean completed;
        try {
            completed = junction.waitFor(10L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            junction.destroyForcibly();
            throw new IOException("Interrupted while creating containment-test junction",
                    interrupted);
        }
        if (!completed) {
            junction.destroyForcibly();
            throw new IOException("Timed out creating containment-test junction",
                    symlinkFailure);
        }
        if (junction.exitValue() != 0
                || !Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            IOException junctionFailure =
                    new IOException("Could not create containment-test directory junction");
            junctionFailure.addSuppressed(symlinkFailure);
            throw junctionFailure;
        }
    }

    private static void cleanupLinksThenTree(Path tempRoot, Path... links) throws IOException {
        IOException unlinkFailure = null;
        for (Path link : links) {
            try {
                unlinkDirectoryLink(tempRoot, link);
            } catch (IOException failure) {
                if (unlinkFailure == null) {
                    unlinkFailure = failure;
                } else {
                    unlinkFailure.addSuppressed(failure);
                }
            }
        }
        if (unlinkFailure != null) {
            // Never walk the temp tree while either directory link might still be present.
            throw unlinkFailure;
        }
        deleteTree(tempRoot);
    }

    private static void unlinkDirectoryLink(Path tempRoot, Path link) throws IOException {
        if (link == null) {
            return;
        }
        Path safeRoot = tempRoot.toAbsolutePath().normalize();
        Path safeLink = link.toAbsolutePath().normalize();
        if (safeLink.equals(safeRoot) || !safeLink.startsWith(safeRoot)) {
            throw new IOException("Refusing to unlink containment-test path outside temp root");
        }
        Files.deleteIfExists(safeLink);
        if (Files.exists(safeLink, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(safeLink)) {
            throw new IOException("Containment-test directory link could not be unlinked");
        }
    }

    private static void checkDeletionRejected(
            Path trustedWorldRoot, Path candidateDirectory, String message) {
        boolean rejected = false;
        try {
            CharacterStorageOperations.deleteContainedDirectoryRecursive(
                    trustedWorldRoot, candidateDirectory);
        } catch (IOException expected) {
            rejected = true;
        }
        check(rejected, message);
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(
                    "Character-storage containment self-test failed: " + message);
        }
    }
}
