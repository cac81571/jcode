package com.jcode.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MruHistoryTest {

    @Test
    void newValueGoesToFront() {
        List<String> updated = MruHistory.promote(List.of("a", "b"), "c", 20);
        assertEquals(List.of("c", "a", "b"), updated);
    }

    @Test
    void reentryMovesExistingToFront() {
        List<String> updated = MruHistory.promote(List.of("a", "b", "c"), "b", 20);
        assertEquals(List.of("b", "a", "c"), updated);
    }

    @Test
    void oldestDroppedWhenOverMax() {
        List<String> updated = MruHistory.promote(List.of("a", "b", "c"), "d", 3);
        assertEquals(List.of("d", "a", "b"), updated);
    }

    @Test
    void blankOrNullNextLeavesListUnchanged() {
        List<String> current = List.of("a", "b");
        assertEquals(current, MruHistory.promote(current, "", 20));
        assertEquals(current, MruHistory.promote(current, null, 20));
        assertTrue(MruHistory.promote(null, "x", 0).isEmpty());
    }

    @Test
    void ignoreCaseTreatsDuplicatesAsSame() {
        List<String> updated = MruHistory.promoteIgnoreCase(
                List.of("C:\\Work\\A", "C:\\Work\\B"), "c:\\work\\a", 12);
        assertEquals(List.of("c:\\work\\a", "C:\\Work\\B"), updated);
    }

    @Test
    void caseSensitiveKeepsDifferentCasing() {
        List<String> updated = MruHistory.promote(List.of("Foo"), "foo", 20);
        assertEquals(List.of("foo", "Foo"), updated);
    }
}
