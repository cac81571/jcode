package com.jcode.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileSetStoreTest {

    private static final String NAME = "jcode-test-fileset-edit";

    @TempDir
    Path dir;

    @AfterEach
    void tearDown() {
        FileSetStore.delete(NAME);
    }

    @Test
    void replaceFilesAddsAndRemovesWithoutDroppingMissingEntries() throws Exception {
        Path first = Files.writeString(dir.resolve("A.java"), "a");
        Path second = Files.writeString(dir.resolve("B.java"), "b");
        Path missing = dir.resolve("gone.java").toAbsolutePath().normalize();

        assertTrue(FileSetStore.save(NAME, List.of(first)));
        assertTrue(FileSetStore.replaceFiles(NAME, List.of(first, missing, second)));

        FileSetStore.FileSet stored = FileSetStore.get(NAME);
        assertEquals(3, stored.files().size());
        assertTrue(stored.files().contains(missing));

        assertTrue(FileSetStore.replaceFiles(NAME, List.of(first, missing)));
        FileSetStore.FileSet afterRemove = FileSetStore.get(NAME);
        assertEquals(2, afterRemove.files().size());
        assertFalse(afterRemove.files().contains(second.toAbsolutePath().normalize()));
        assertTrue(afterRemove.files().contains(missing));
    }
}
