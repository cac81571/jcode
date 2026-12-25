package com.jcode.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceFilesTest {

    @TempDir
    Path root;

    @Test
    void indexCachesRelativePathsAndSkipsHeavyDirectories() throws Exception {
        Files.createDirectories(root.resolve("src/main"));
        Files.writeString(root.resolve("src/main/App.java"), "class App {}");
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/App.class"), "x");
        Files.writeString(root.resolve("README.md"), "hi");

        List<WorkspaceFiles.IndexedFile> indexed = WorkspaceFiles.index(root);

        assertEquals(2, indexed.size());
        assertTrue(indexed.stream().anyMatch(file -> file.relative().equals("src/main/App.java")));
        assertTrue(indexed.stream().anyMatch(file -> file.relative().equals("README.md")));
        assertFalse(indexed.stream().anyMatch(file -> file.relative().contains("target")));
        assertSame(indexed, WorkspaceFiles.cachedIndex(root));
        assertNotNull(WorkspaceFiles.cachedIndex(root.resolve(".")));
    }

    @Test
    void filterRanksFilenamePrefixAndHonorsFolderAndExtension() throws Exception {
        Files.createDirectories(root.resolve("src/ui"));
        Files.writeString(root.resolve("src/ui/QuickOpen.java"), "x");
        Files.writeString(root.resolve("src/ui/OpenQuick.txt"), "x");
        Files.writeString(root.resolve("notes.md"), "x");
        List<WorkspaceFiles.IndexedFile> indexed = WorkspaceFiles.index(root);

        List<WorkspaceFiles.Hit> hits = WorkspaceFiles.filterIndexed(indexed, "quick", "src/ui", "java", 0);

        assertEquals(1, hits.size());
        assertEquals("src/ui/QuickOpen.java", hits.getFirst().relative());
        assertTrue(hits.getFirst().score() < 100);
    }

    @Test
    void filterLimitKeepsTheBestHits() throws Exception {
        for (int i = 0; i < 5; i++) {
            Files.writeString(root.resolve("File" + i + ".java"), "x");
        }
        List<WorkspaceFiles.IndexedFile> indexed = WorkspaceFiles.index(root);

        List<WorkspaceFiles.Hit> hits = WorkspaceFiles.filterIndexed(indexed, "file", "", "java", 2);

        assertEquals(2, hits.size());
    }
}
