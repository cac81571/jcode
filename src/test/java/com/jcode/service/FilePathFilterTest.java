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

    @Test
    void fileIncludeAndExtIncludeAreAnded() throws Exception {
        Path bean = Files.writeString(root.resolve("LegacyReportBean.java"), "x");
        Path dao = Files.writeString(root.resolve("CustomerDao.java"), "x");
        Path other = Files.writeString(root.resolve("LegacyReportBean.txt"), "x");

        FilePathFilter filter = FilePathFilter.parse("*Bean.java", null, null, null, "java", null);

        assertTrue(filter.accept(root, bean));
        assertFalse(filter.accept(root, dao));
        assertFalse(filter.accept(root, other));
    }

    @Test
    void fileIncludeAloneStillFilters() throws Exception {
        Path bean = Files.writeString(root.resolve("LegacyReportBean.java"), "x");
        Path dao = Files.writeString(root.resolve("CustomerDao.java"), "x");

        FilePathFilter filter = FilePathFilter.parse("*Bean.java", null, null, null);

        assertTrue(filter.accept(root, bean));
        assertFalse(filter.accept(root, dao));
    }

    @Test
    void extExcludeRejectsMatchingExtension() throws Exception {
        Path java = Files.writeString(root.resolve("A.java"), "x");
        Path txt = Files.writeString(root.resolve("A.txt"), "x");

        FilePathFilter filter = FilePathFilter.parse(null, null, null, null, null, "txt");

        assertTrue(filter.accept(root, java));
        assertFalse(filter.accept(root, txt));
    }

    @Test
    void fileIncludeWithoutExtensionMatchesAnyExtension() throws Exception {
        Path beanJava = Files.writeString(root.resolve("LegacyReportBean.java"), "x");
        Path beanXml = Files.writeString(root.resolve("LegacyReportBean.xml"), "x");
        Path dao = Files.writeString(root.resolve("CustomerDao.java"), "x");

        FilePathFilter filter = FilePathFilter.parse("*Bean", null, null, null);

        assertTrue(filter.accept(root, beanJava));
        assertTrue(filter.accept(root, beanXml));
        assertFalse(filter.accept(root, dao));
    }

    @Test
    void fileIncludeWithoutExtensionPlusExtInclude() throws Exception {
        Path beanJava = Files.writeString(root.resolve("LegacyReportBean.java"), "x");
        Path beanXml = Files.writeString(root.resolve("LegacyReportBean.xml"), "x");

        FilePathFilter filter = FilePathFilter.parse("*Bean", null, null, null, "java", null);

        assertTrue(filter.accept(root, beanJava));
        assertFalse(filter.accept(root, beanXml));
    }
}
