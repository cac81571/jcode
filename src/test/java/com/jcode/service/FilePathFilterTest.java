package com.jcode.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilePathFilterTest {

    @TempDir
    Path root;

    @Test
    void bareFileGlobMatchesRootAndNestedFiles() throws Exception {
        Path readme = Files.writeString(root.resolve("README.md"), "x");
        Path nested = Files.writeString(Files.createDirectories(root.resolve("docs")).resolve("README.md"), "x");
        Path other = Files.writeString(root.resolve("notes.txt"), "x");

        FilePathFilter filter = FilePathFilter.parse("*.md", null, null, null);

        assertTrue(filter.accept(root, readme));
        assertTrue(filter.accept(root, nested));
        assertFalse(filter.accept(root, other));
    }

    @Test
    void doubleStarFilePatternMatchesRootFile() throws Exception {
        Path makefile = Files.writeString(root.resolve("Makefile"), "x");
        Path nested = Files.writeString(Files.createDirectories(root.resolve("build")).resolve("Makefile"), "x");

        FilePathFilter filter = FilePathFilter.parse("**/Makefile", null, null, null);

        assertTrue(filter.accept(root, makefile));
        assertTrue(filter.accept(root, nested));
    }

    @Test
    void pathQualifiedGlobStillRequiresThatDirectory() throws Exception {
        Path rootJava = Files.writeString(root.resolve("Root.java"), "x");
        Path nested = Files.writeString(Files.createDirectories(root.resolve("src")).resolve("A.java"), "x");

        FilePathFilter filter = FilePathFilter.parse("src/*.java", null, null, null);

        assertFalse(filter.accept(root, rootJava));
        assertTrue(filter.accept(root, nested));
    }
}
