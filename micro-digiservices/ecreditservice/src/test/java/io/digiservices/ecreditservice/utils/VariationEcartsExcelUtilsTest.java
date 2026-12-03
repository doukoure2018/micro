package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.PhotoEcartDtos.DetailCouple;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.DetailsVariations;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.EcritureSansMouvementRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.ExplicationRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.MouvementSansEcritureRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointExcluDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointJour;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCompteDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCoupleDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationsDto;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Le classeur des variations s'ouvre, porte ses trois feuilles et ses chiffres au bon endroit. */
class VariationEcartsExcelUtilsTest {

    private static PointJour photo(LocalDate jour) {
        return new PointJour(jour, "COMPTES", new BigDecimal("8826182619.88"), null, null, 2357, 1163, 1194, 185, 185, true, null, null, null);
    }

    @Test
    @DisplayName("trois feuilles, un couple avec son resume d'operations, un couple sans")
    void classeurComplet() throws Exception {
        VariationCoupleDto avec = new VariationCoupleDto("704", "CAISSE DE SINKO", "SINKO", "GUINEE FORESTIERE",
                "24100000002", "CC011", new BigDecimal("31589739.70"), new BigDecimal("-152155260.30"),
                new BigDecimal("-183745000"), new BigDecimal("119573361.33"), new BigDecimal("-303318361.33"),
                "Écart", "Écart", "Écart aggravé", "Les deux côtés", "l'écart se creuse", 12L, "A_INSTRUIRE",
                new ExplicationRecue(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 26), 40, 3,
                        new BigDecimal("-9195000"), 3, new BigDecimal("-9195000"), 0, BigDecimal.ZERO,
                        "3 × FRAIS DE TENUE DE COMPTE (9 195 000,00)", 48, new BigDecimal("303318361.33"), null,
                        3, new BigDecimal("-183745000"), null, new BigDecimal("-183745000"), BigDecimal.ZERO,
                        "Baisse de l'écart de 183 745 000,00 : soldes de comptes clients qui ne suivent pas leurs mouvements", null, null, null, null));
        VariationCoupleDto sans = new VariationCoupleDto("208", "CAISSE DE SINTA", "TELIMELE", "BASSE GUINEE",
                "24100000002", "CC011", new BigDecimal("11572395"), new BigDecimal("-12764105"), new BigDecimal("-24336500"),
                new BigDecimal("-25111659.82"), new BigDecimal("775159.82"), "Écart", "Écart", "Écart aggravé",
                "Les deux côtés", "l'écart se creuse", null, null, null);
        VariationCompteDto compte = new VariationCompteDto("24100000002", "CC011", 2, new BigDecimal("-208081500"),
                new BigDecimal("208081500"), "Les deux côtés", 0, 2, 0, 0, 0, 0, 0,
                new BigDecimal("208081500"), BigDecimal.ZERO);
        VariationsDto v = new VariationsDto(photo(LocalDate.of(2026, 11, 26)), photo(LocalDate.of(2026, 11, 25)),
                new BigDecimal("1000"), 185, List.of(new PointExcluDto("951", "SIEGE", true, false)), 2,
                new BigDecimal("208081500"), BigDecimal.ZERO, new BigDecimal("1.0000"), List.of(compte), List.of(avec, sans));

        byte[] octets = VariationEcartsExcelUtils.classeur("COMPTES", v);
        assertTrue(octets.length > 2000);
        assertEquals("Variations_ecarts_COMPTES_2026-11-25_2026-11-26.xlsx", VariationEcartsExcelUtils.nomFichier("COMPTES", v));
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(octets))) {
            assertEquals(3, wb.getNumberOfSheets());
            Sheet comptes = wb.getSheet("Par compte");
            assertEquals("24100000002", comptes.getRow(5).getCell(0).getStringCellValue(), "sans borne, pas de ligne de borne");
            assertEquals(-208081500d, comptes.getRow(5).getCell(3).getNumericCellValue(), 0.001);
            Sheet couples = wb.getSheet("Par point de service");
            assertEquals("CAISSE DE SINKO", couples.getRow(1).getCell(2).getStringCellValue());
            assertEquals("À instruire (fiche 12)", couples.getRow(1).getCell(16).getStringCellValue());
            assertEquals(3d, couples.getRow(1).getCell(18).getNumericCellValue(), 0.001);
            assertEquals("non lu", couples.getRow(2).getCell(17).getStringCellValue());
            assertEquals("951", wb.getSheet("Points exclus").getRow(2).getCell(0).getStringCellValue());
            assertTrue(couples.getRow(1).getCell(33).getStringCellValue().startsWith("Baisse de l'écart"));
        }
    }

    @Test
    @DisplayName("V226 : les transactions des seuls couples en variation, la plus lourde d'abord, situees et bouclees")
    void feuillesDeTransactions() throws Exception {
        VariationCoupleDto mali = new VariationCoupleDto("913", "CAISSE DE MALI", "MALI", "MOYENNE GUINEE",
                "24100000000", "CC002", new BigDecimal("5000000"), new BigDecimal("-5000000"), new BigDecimal("-10000000"),
                new BigDecimal("-22863000"), new BigDecimal("12863000"), "Écart", "Écart", "Écart aggravé",
                "Les deux côtés", "l'écart se creuse", null, null,
                new ExplicationRecue(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 26), 7, 0, BigDecimal.ZERO,
                        2, new BigDecimal("-700"), 3, new BigDecimal("-10000000"), null, 7, new BigDecimal("-22863000"), null,
                        0, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, "Baisse de 10 M", null, null, 1, new BigDecimal("-3355000")));
        VariationsDto v = new VariationsDto(photo(LocalDate.of(2026, 11, 26)), photo(LocalDate.of(2026, 11, 25)),
                new BigDecimal("1000"), 185, List.of(), 1, BigDecimal.ZERO, BigDecimal.ZERO, null, List.of(), List.of(mali));
        var petite = new EcritureSansMouvementRecue(85000001L, 1, LocalDateTime.of(2026, 11, 25, 9, 0), "CG", "1",
                "Écriture manuelle", "REGUL", "C", new BigDecimal("1000"), "BTELIANO", "Sans mouvement", new BigDecimal("-1000"));
        var grosse = new EcritureSansMouvementRecue(85142377L, 1, LocalDateTime.of(2026, 11, 25, 12, 53), "CG", "6",
                "Écriture d'ajustage", "ANNUL CORRECTION RETRAIT", "C", new BigDecimal("10000000"), "MCAMARA",
                "Sans mouvement", new BigDecimal("-10000000"));
        var horsVariation = new EcritureSansMouvementRecue(1L, 1, null, "CG", "1", "x", "AUTRE PS", "D",
                new BigDecimal("5"), "u", "Sans mouvement", new BigDecimal("5"));
        var mouvement = new MouvementSansEcritureRecue(17897668L, LocalDateTime.of(2026, 11, 25, 10, 0), "35/03",
                "FRAIS DE TENUE", "91300200006847", "CC002", "D", new BigDecimal("700"), new BigDecimal("-700"),
                "FRAIS", "SYSTEME", "Sans écriture");
        DetailsVariations details = new DetailsVariations(
                List.of(new DetailCouple<>("913", "24100000000", petite), new DetailCouple<>("913", "24100000000", grosse),
                        new DetailCouple<>("612", "24100000000", horsVariation)),
                List.of(new DetailCouple<>("913", "24100000000", mouvement)),
                List.of(), List.of(), List.of());

        byte[] octets = VariationEcartsExcelUtils.classeur("COMPTES", v, details);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(octets))) {
            Sheet e = wb.getSheet("Écritures sans mouvement");
            assertNotNull(e);
            assertEquals("CAISSE DE MALI", e.getRow(2).getCell(2).getStringCellValue());
            assertEquals(-10000000d, e.getRow(2).getCell(5).getNumericCellValue(), 0.001, "la variation du couple sur chaque ligne");
            assertEquals("85142377", e.getRow(2).getCell(6).getStringCellValue(), "la plus lourde d'abord, numero en texte");
            assertEquals("85000001", e.getRow(3).getCell(6).getStringCellValue());
            assertNull(e.getRow(4), "le couple 612 n'est pas en variation : sa ligne ne sort pas");
            Sheet m = wb.getSheet("Mouvements sans écriture");
            assertEquals("91300200006847", m.getRow(2).getCell(10).getStringCellValue());
            assertNull(wb.getSheet("Comptes clients touchés"), "une feuille sans ligne n'est pas creee");
            assertNull(wb.getSheet("Jour par jour"), "deux photos seulement : pas de feuille jour par jour");
            Sheet couples = wb.getSheet("Par point de service");
            assertEquals("détail incomplet : 2 écritures sur 3, 1 mouvements sur 2, 0 comptes clients sur 7",
                    couples.getRow(1).getCell(34).getStringCellValue());
            assertEquals(-3355000d, couples.getRow(1).getCell(32).getNumericCellValue(), 0.001, "le montant a cheval (V228)");
        }
    }

    @Test
    @DisplayName("une semaine : la feuille jour par jour porte chaque photo et sa variation")
    void jourParJour() throws Exception {
        VariationsDto v = new VariationsDto(photo(LocalDate.of(2026, 11, 30)), photo(LocalDate.of(2026, 11, 23)),
                new BigDecimal("1000"), 185, List.of(), 1, BigDecimal.ZERO, BigDecimal.ZERO, null, List.of(),
                List.of(new VariationCoupleDto("704", "SINKO", "SINKO", "GF", "24100000002", "CC011", BigDecimal.ONE,
                        BigDecimal.TEN, new BigDecimal("9"), null, null, "Écart", "Écart", "Écart aggravé", null, "x",
                        null, null, null)));
        DetailsVariations d = new DetailsVariations(List.of(), List.of(), List.of(), List.of(),
                List.of(photo(LocalDate.of(2026, 11, 23)), photo(LocalDate.of(2026, 11, 26)), photo(LocalDate.of(2026, 11, 30))));
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(VariationEcartsExcelUtils.classeur("COMPTES", v, d)))) {
            Sheet j = wb.getSheet("Jour par jour");
            assertNotNull(j);
            assertEquals("30/11/2026", j.getRow(4).getCell(0).getStringCellValue());
            assertEquals(0d, j.getRow(4).getCell(3).getNumericCellValue(), 0.001);
        }
    }

    @Test
    @DisplayName("sans reference, le classeur dit qu'il n'y a rien a comparer et ne tombe pas")
    void sansReference() throws Exception {
        VariationsDto v = new VariationsDto(photo(LocalDate.of(2026, 11, 26)), null, new BigDecimal("1000"), 0,
                List.of(), 0, null, null, null, List.of(), List.of());
        byte[] octets = VariationEcartsExcelUtils.classeur("DAT", v);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(octets))) {
            assertEquals(2, wb.getNumberOfSheets());
            assertTrue(wb.getSheet("Par compte").getRow(1).getCell(0).getStringCellValue().contains("rien à comparer"));
        }
        assertEquals("Variations_ecarts_DAT_2026-11-26.xlsx", VariationEcartsExcelUtils.nomFichier("DAT", v));
    }
}
