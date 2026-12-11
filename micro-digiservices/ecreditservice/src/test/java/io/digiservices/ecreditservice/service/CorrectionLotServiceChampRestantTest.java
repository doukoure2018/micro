package io.digiservices.ecreditservice.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** V238 lot 2 : le champ que l'ecran met en evidence quand une anomalie du lot reste a lever. */
class CorrectionLotServiceChampRestantTest {

    @Test
    void lePremierChampEncoreVideDansLOrdreDuLot() {
        assertEquals("fecVencim", CorrectionLotService.premierChampRestant("PIECE,EXPIRATION",
                true, true, true, true, false, true));
        assertEquals("typePiece", CorrectionLotService.premierChampRestant("PIECE,EXPIRATION",
                true, true, false, true, false, true));
        assertEquals("telPrincipal", CorrectionLotService.premierChampRestant("TELEPHONE,PROFESSION",
                true, false, true, true, true, false));
    }

    @Test
    void rienQuandToutEstLeveOuSansAnomalie() {
        assertNull(CorrectionLotService.premierChampRestant("PIECE,EXPIRATION", true, true, true, true, true, true));
        assertNull(CorrectionLotService.premierChampRestant(null, false, false, false, false, false, false));
        assertNull(CorrectionLotService.premierChampRestant("", false, false, false, false, false, false));
    }

    @Test
    void leChampEtLeMessageVisentLaMemeAnomalie() {
        String message = CorrectionLotService.refusAnomaliesRestantes("EXPIRATION", true, true, true, true, false, true);
        String champ = CorrectionLotService.premierChampRestant("EXPIRATION", true, true, true, true, false, true);
        assertEquals("fecVencim", champ);
        assertEquals(true, message != null && message.contains("Il reste à renseigner"));
    }
}
