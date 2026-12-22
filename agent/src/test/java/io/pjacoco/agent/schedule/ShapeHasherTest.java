package io.pjacoco.agent.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.pjacoco.agent.store.ClassProbes;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** BSA: the shape of a scheduled run identifies exactly which probes it executed. */
class ShapeHasherTest {

    private static Map<Long, ClassProbes> of(Object... idAndProbes) {
        Map<Long, ClassProbes> m = new LinkedHashMap<Long, ClassProbes>();
        for (int i = 0; i < idAndProbes.length; i += 2) {
            m.put((Long) idAndProbes[i], new ClassProbes("C" + idAndProbes[i], (boolean[]) idAndProbes[i + 1]));
        }
        return m;
    }

    @Test
    @DisplayName("BSA-REQ-013: the same probes give the same shape whatever the class order")
    void sameProbesGiveTheSameShapeWhateverTheClassOrder() throws Exception {
        String a = ShapeHasher.hash(of(1L, new boolean[] {true, false}, 2L, new boolean[] {false, true}));
        String b = ShapeHasher.hash(of(2L, new boolean[] {false, true}, 1L, new boolean[] {true, false}));
        assertEquals(a, b);
        assertEquals(ShapeHasher.HEX_LENGTH, a.length());
    }

    @Test
    @DisplayName("BSA-REQ-013: a different probe gives a different shape")
    void aDifferentProbeGivesADifferentShape() throws Exception {
        assertNotEquals(ShapeHasher.hash(of(1L, new boolean[] {true, false})),
                ShapeHasher.hash(of(1L, new boolean[] {true, true})));
    }

    @Test
    @DisplayName("BSA-REQ-013: a different class gives a different shape")
    void aDifferentClassGivesADifferentShape() throws Exception {
        assertNotEquals(ShapeHasher.hash(of(1L, new boolean[] {true})), ShapeHasher.hash(of(2L, new boolean[] {true})));
    }

    @Test
    @DisplayName("BSA-REQ-013: the probe count is part of the shape")
    void probeCountIsPartOfTheShape() throws Exception {
        assertNotEquals(ShapeHasher.hash(of(1L, new boolean[] {true})),
                ShapeHasher.hash(of(1L, new boolean[] {true, false})));
    }
}
