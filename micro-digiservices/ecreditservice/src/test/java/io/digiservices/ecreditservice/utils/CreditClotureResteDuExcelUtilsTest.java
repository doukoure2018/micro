package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.CompteurDto;
import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.LigneDto;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Le classeur se construit sans police (comme en production) et chaque colonne a son en-tete. */
class CreditClotureResteDuExcelUtilsTest {

    @Test
    @DisplayName("quatre feuilles, et autant de cellules par ligne que d'en-tetes")
    void classeurComplet() throws Exception {
        LigneDto l = LigneDto.builder().id(1L).codAgencia("322").desAgencia("PS 322").numCredito(499975L)
                .nomCliente("CLIENT").codCliente("32200001234").famille("INTERETS_NON_ENCAISSES")
                .familleLibelle("Intérêts non encaissés").monCredito(new BigDecimal("50000000"))
                .fecCancelacion(LocalDate.of(2026, 12, 10)).nbEcheances(2)
                .resteCapital(BigDecimal.ZERO).resteInterets(new BigDecimal("7015166.67"))
                .resteAutres(BigDecimal.ZERO).resteTotal(new BigDecimal("7015166.67"))
                .prelevementPartiel(true).recuperableSurCompte(true).soldeCompteRemb(new BigDecimal("8000000"))
                .estATraiter(true).build();
        CompteurDto g = CompteurDto.builder().cle("INTERETS_NON_ENCAISSES").libelle("Intérêts non encaissés")
                .nb(1).nbATraiter(1).nbRecuperables(1).resteTotal(new BigDecimal("7015166.67"))
                .resteCapital(BigDecimal.ZERO).build();

        byte[] octets = CreditClotureResteDuExcelUtils.classeur(List.of(l), List.of(g), List.of(g), List.of(g), 1);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(octets))) {
            assertEquals(4, wb.getNumberOfSheets());
            Sheet detail = wb.getSheetAt(0);
            Row entetes = detail.getRow(3);
            Row ligne = detail.getRow(4);
            assertEquals(entetes.getLastCellNum(), ligne.getLastCellNum(),
                    "une colonne sans en-tete, ou un en-tete sans colonne");
            assertEquals(499975d, ligne.getCell(2).getNumericCellValue());
        }
    }

    @Test
    @DisplayName("second volet : quatre feuilles, colonnes alignees, solde SAF et capital sans echeance presents")
    void classeurSansEcheancier() throws Exception {
        LigneDto l = LigneDto.builder().id(2L).volet("SANS_ECHEANCIER").codAgencia("558").desAgencia("PS 558")
                .numCredito(551319L).nomCliente("CLIENT").codCliente("55800001234").famille("PLAN_AMPUTE")
                .familleLibelle("Échéances manquantes").monCredito(new BigDecimal("24000000"))
                .monSaldo(new BigDecimal("22400000")).capitalOuvert(BigDecimal.ZERO)
                .resteCapital(new BigDecimal("22400000")).resteTotal(new BigDecimal("22400000"))
                .nbLignesPlan(1).nbEcheancesPrevues(13).nbEcheances(0)
                .derniereEcheance(LocalDate.of(2027, 1, 8)).estATraiter(true).build();
        CompteurDto g = CompteurDto.builder().cle("PLAN_AMPUTE").libelle("Échéances manquantes")
                .nb(1).nbATraiter(1).nbRecuperables(0).resteTotal(new BigDecimal("22400000"))
                .resteCapital(new BigDecimal("22400000")).soldeSaf(new BigDecimal("22400000")).build();

        byte[] octets = CreditClotureResteDuExcelUtils.classeurSansEcheancier(
                List.of(l), List.of(g), List.of(g), List.of(g), 1);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(octets))) {
            assertEquals(4, wb.getNumberOfSheets());
            Sheet detail = wb.getSheetAt(0);
            Row entetes = detail.getRow(3);
            Row ligne = detail.getRow(4);
            assertEquals(entetes.getLastCellNum(), ligne.getLastCellNum(),
                    "une colonne sans en-tete, ou un en-tete sans colonne");
            assertEquals("Solde SAF (GNF)", entetes.getCell(7).getStringCellValue());
            assertEquals(22400000d, ligne.getCell(7).getNumericCellValue());
            assertEquals("Capital sans échéance (GNF)", entetes.getCell(9).getStringCellValue());
            assertEquals(22400000d, ligne.getCell(9).getNumericCellValue());
            Row synthese = wb.getSheetAt(1).getRow(4);
            assertEquals(wb.getSheetAt(1).getRow(3).getLastCellNum(), synthese.getLastCellNum());
            assertEquals(22400000d, synthese.getCell(5).getNumericCellValue(), "le solde SAF du regroupement");
        }
    }
}
