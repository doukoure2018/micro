package io.digiservices.ecreditservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le frein des adresses publiques : par adresse, au total, et remis à zéro chaque minute. */
class LimiteAppelsPublicsTest {

    private static LimiteAppelsPublics limite(int parAdresse, int total) {
        LimiteAppelsPublics l = new LimiteAppelsPublics();
        ReflectionTestUtils.setField(l, "parAdresse", parAdresse);
        ReflectionTestUtils.setField(l, "total", total);
        return l;
    }

    @Test
    void parAdresse_puisNouvelleMinute() {
        LimiteAppelsPublics l = limite(3, 100);
        for (int i = 0; i < 3; i++) {
            assertTrue(l.admet("10.0.0.1", 500));
        }
        assertFalse(l.admet("10.0.0.1", 500));
        assertTrue(l.admet("10.0.0.2", 500));    // une autre adresse n'est pas touchée
        assertTrue(l.admet("10.0.0.1", 501));    // la minute suivante repart de zéro
    }

    @Test
    void totalToutesAdressesConfondues() {
        LimiteAppelsPublics l = limite(3, 5);
        for (int i = 0; i < 5; i++) {
            assertTrue(l.admet("10.0.1." + i, 7));
        }
        assertFalse(l.admet("10.0.1.99", 7));    // l'adresse est neuve, mais le total est atteint
        assertFalse(l.admet(null, 7));
        assertTrue(l.admet(null, 8));
    }
}
