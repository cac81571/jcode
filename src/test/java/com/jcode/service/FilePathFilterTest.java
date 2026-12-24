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
    void fileIncludeRequiresExtensionInPattern() throws Exception {
        Path bean = Files.writeString(root.resolve("LegacyReportBean.java"), "x");
        Path dao = Files.writeString(root.resolve("CustomerDao.java"), "x");

        FilePathFilter withExt = FilePathFilter.parse("*Bean.java", null, null, null);
        FilePathFilter withoutExt = FilePathFilter.parse("*Bean", null, null, null);

        assertTrue(withExt.accept(root, bean));
        assertFalse(withExt.accept(root, dao));
        assertFalse(withoutExt.accept(root, bean));
    }

    @Test
    void extIncludeAndExcludeMatchTheFinalExtension() throws Exception {
        Path java = Files.writeString(root.resolve("A.java"), "x");
        Path xml = Files.writeString(root.resolve("B.xml"), "x");
        Path nested = Files.writeString(Files.createDirectories(root.resolve("src")).resolve("C.JAVA"), "x");

        FilePathFilter includeJava = FilePathFilter.parse(null, null, null, null, "*.java", null);
        FilePathFilter excludeXml = FilePathFilter.parse(null, null, null, null, null, ".xml");
        FilePathFilter javaFilesAndXmlExt = FilePathFilter.parse("*.java", null, null, null, "xml", null);

        assertTrue(includeJava.accept(root, java));
        assertTrue(includeJava.accept(root, nested));
        assertFalse(includeJava.accept(root, xml));
        assertTrue(excludeXml.accept(root, java));
        assertFalse(excludeXml.accept(root, xml));
        assertFalse(javaFilesAndXmlExt.accept(root, java));
        assertFalse(javaFilesAndXmlExt.accept(root, xml));
        assertTrue(includeJava.hasFileIncludes());
    }
}
