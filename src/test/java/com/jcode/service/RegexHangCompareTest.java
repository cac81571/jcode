package com.jcode.service;

import com.jcode.model.SearchMatch;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RegexHangCompareTest {

    @Test
    void javaEngineSkipsOversizedLinesForGreedyRegex() {
        StringBuilder line = new StringBuilder(SearchService.MAX_LINE_CHARS + 500);
        for (int i = 0; i < SearchService.MAX_LINE_CHARS + 400; i++) {
            line.append((char) ('a' + (i % 26)));
        }
        line.append("daoX\nshort daoY line\n");
        long t0 = System.nanoTime();
        List<SearchMatch> hits = SearchService.findInText(
                line.toString(), Path.of("long.txt"), ".+dao.", false, false, true);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(ms < 1_000, "Java .+dao. on long line hung: " + ms + "ms");
        assertTrue(hits.size() >= 1, "expected match on short line");
        assertTrue(hits.stream().allMatch(m -> m.lineText().length() <= SearchService.MAX_LINE_CHARS));
    }

    @Test
    void trailingDotRegexShouldFinish() throws Exception {
        Path rg = RipgrepLocator.resolve();
        Assumptions.assumeTrue(rg != null);
        Path root = Path.of(System.getProperty("user.home"),
                "Downloads", "jakarta-analyzer-sample", "sample");
        Assumptions.assumeTrue(Files.isDirectory(root), "missing " + root);

        long a = timed(rg, root, ".+dao");
        long b = timed(rg, root, ".+dao.");
        System.out.println(".+dao ms=" + a + " .+dao. ms=" + b);
        assertTrue(b < 5_000, ".+dao. hung: " + b + "ms (.+dao was " + a + "ms)");
    }

    private static long timed(Path rg, Path root, String query) {
        List<SearchMatch> matches = new ArrayList<>();
        long t0 = System.nanoTime();
        WorkspaceSearch.Handle handle = new WorkspaceSearch.Handle();
        Thread watchdog = new Thread(() -> {
            try {
                TimeUnit.SECONDS.sleep(8);
                handle.cancel();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        WorkspaceSearch.Outcome outcome = WorkspaceSearch.run(
                rg,
                new WorkspaceSearch.Request(root, query, false, false, true, null, null, null, null),
                handle,
                matches::addAll
        );
        watchdog.interrupt();
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println(query + " -> ms=" + ms + " matches=" + matches.size()
                + " cancelled=" + outcome.cancelled() + " err=" + outcome.error());
        return ms;
    }
}
