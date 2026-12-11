package io.digiservices.ecreditservice.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Le score des directeurs d'agence : l'exemple du document du 11/12/2026, et les garde-fous. */
class CorrectionScoreDaCalculTest {

    static final Map<String, Object> PARAMETRES = Map.ofEntries(
            Map.entry("scorePoidsAssainissement", 40), Map.entry("scorePoidsCouverture", 20), Map.entry("scorePoidsDelai", 20),
            Map.entry("scorePoidsReactivite", 10), Map.entry("scorePoidsQualite", 10),
            Map.entry("scoreDelaiPleinJours", 7), Map.entry("scoreDelaiNulJours", 30),
            Map.entry("scoreQualitePleinePct", 5), Map.entry("scoreQualiteNullePct", 30),
            Map.entry("scoreStockMin", 10), Map.entry("scorePetitsLotsPct", 5), Map.entry("scorePetitsLotsReste", 50));

    private static Map<String, Object> ligne(Object... kv) {
        Map<String, Object> l = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            l.put((String) kv[i], kv[i + 1]);
        }
        return l;
    }

    @Test
    @DisplayName("MAMOU : 129 fiches validees en 2,9 j sur un stock de 150 -> 91, classe A")
    void mamou() {
        Map<String, Object> l = ligne("lots", 1L, "importees", 129L, "validees", 129L, "refuseesImport", 0L, "dejaConformes", 0L,
                "delaiPondere", 2.9, "validees7j", 118L, "aValiderAnciennes", 0L, "tailleMediane", 129.0,
                "stockReference", 150L, "stockActuel", 21L);
        CorrectionScoreDaCalcul.calculer(l, PARAMETRES);
        assertEquals(new BigDecimal("34.4"), l.get("ptsAssainissement"));
        assertEquals(new BigDecimal("17.2"), l.get("ptsCouverture"));
        assertEquals(new BigDecimal("20.0"), l.get("ptsDelai"));
        assertEquals(new BigDecimal("10.0"), l.get("ptsReactivite"));
        assertEquals(new BigDecimal("10.0"), l.get("ptsQualite"));
        assertEquals(new BigDecimal("91.6"), l.get("score"));
        assertEquals("A", l.get("classe"));
        assertEquals(false, l.get("signalPetitsLots"));
    }

    @Test
    @DisplayName("MACENTA : 4 lots de 1 a 3 fiches sur un stock de 200 -> classe D, signal petits lots")
    void macenta() {
        Map<String, Object> l = ligne("lots", 4L, "importees", 8L, "validees", 2L, "refuseesImport", 6L, "dejaConformes", 3L,
                "delaiPondere", 1.0, "validees7j", 2L, "aValiderAnciennes", 0L, "tailleMediane", 1.5,
                "stockReference", 200L, "stockActuel", 198L);
        CorrectionScoreDaCalcul.calculer(l, PARAMETRES);
        assertEquals("D", l.get("classe"));
        assertEquals(true, l.get("signalPetitsLots"), "mediane 1,5 < 5 % de 200 et plus de 50 fiches restent");
        assertEquals(new BigDecimal("0.0"), l.get("ptsQualite"), "9 refusees ou deja conformes sur 14 presentees : 64 %");
        assertTrue(((BigDecimal) l.get("score")).doubleValue() < 35, "au nombre de lots, MACENTA serait premier : " + l.get("score"));
    }

    @Test
    @DisplayName("sans import : zero point, pas 20 points de reactivite et de qualite gratuits")
    void sansImport() {
        Map<String, Object> l = ligne("lots", 0L, "importees", 0L, "validees", 0L, "refuseesImport", 0L, "dejaConformes", 0L,
                "validees7j", 0L, "aValiderAnciennes", 0L, "stockReference", 120L, "stockActuel", 120L);
        CorrectionScoreDaCalcul.calculer(l, PARAMETRES);
        assertEquals(new BigDecimal("0.0"), l.get("score"));
        assertEquals("D", l.get("classe"));
        assertEquals(false, l.get("signalPetitsLots"));
    }

    @Test
    @DisplayName("non note : pas de photo SAF, ou stock sous le seuil")
    void nonNote() {
        Map<String, Object> sansPhoto = ligne("lots", 1L, "importees", 10L, "validees", 10L, "validees7j", 10L, "aValiderAnciennes", 0L);
        CorrectionScoreDaCalcul.calculer(sansPhoto, PARAMETRES);
        assertEquals("N", sansPhoto.get("classe"));
        assertNull(sansPhoto.get("score"));
        assertNull(sansPhoto.get("couverturePct"));
        Map<String, Object> petit = ligne("lots", 1L, "importees", 4L, "validees", 4L, "validees7j", 4L, "aValiderAnciennes", 0L,
                "stockReference", 4L, "stockActuel", 0L, "delaiPondere", 1.0);
        CorrectionScoreDaCalcul.calculer(petit, PARAMETRES);
        assertEquals("N", petit.get("classe"));
        assertTrue(String.valueOf(petit.get("motifNonNote")).contains("4 < 10"));
    }

    @Test
    @DisplayName("le delai et la qualite sont lineaires entre « plein » et « nul » ; le DA qui laisse attendre perd en reactivite")
    void baremes() {
        assertEquals(1.0, CorrectionScoreDaCalcul.lineaire(7, 7, 30));
        assertEquals(0.5, CorrectionScoreDaCalcul.lineaire(18.5, 7, 30), 1e-9);
        assertEquals(0.0, CorrectionScoreDaCalcul.lineaire(30, 7, 30));
        Map<String, Object> labe = ligne("lots", 1L, "importees", 332L, "validees", 44L, "refuseesImport", 0L, "dejaConformes", 0L,
                "delaiPondere", 5.0, "validees7j", 44L, "aValiderAnciennes", 105L, "tailleMediane", 332.0,
                "stockReference", 400L, "stockActuel", 356L);
        CorrectionScoreDaCalcul.calculer(labe, PARAMETRES);
        assertEquals(new BigDecimal("29.5"), labe.get("reactivitePct"), "44 validees pour 105 saisies qui attendent");
        assertEquals(new BigDecimal("3.0"), labe.get("ptsReactivite"));
    }
}
