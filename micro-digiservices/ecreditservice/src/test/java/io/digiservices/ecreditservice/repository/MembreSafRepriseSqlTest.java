package io.digiservices.ecreditservice.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le fragment de la reprise : borde d'espaces, et il reprend bien les « inconnus » (08/12/2026). */
class MembreSafRepriseSqlTest {

    @Test
    @DisplayName("A_REVERIFIER est borde d'espaces et relit les inconnus une fois par jour")
    void fragment() {
        String f = MembreSafRepriseRepository.A_REVERIFIER;
        assertTrue(f.startsWith(" ") && f.endsWith(" "), "fragment concatene : espaces aux deux bords");
        assertTrue(f.contains("d.membre_inconnu_saf AND"), "les inconnus doivent etre relus");
        assertTrue(f.contains("INTERVAL '1 day'"), "une fois par jour, pas a chaque heure");
    }
}
