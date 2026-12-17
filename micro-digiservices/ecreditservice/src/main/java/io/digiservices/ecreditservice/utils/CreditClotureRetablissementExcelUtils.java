package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository.Ligne;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Le journal des retablissements de credits clotures, pour l'audit. Largeurs fixes :
 * {@code autoSizeColumn} casse l'export en production (aucune police dans l'image).
 */
public final class CreditClotureRetablissementExcelUtils {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private CreditClotureRetablissementExcelUtils() {
    }

    public static byte[] classeur(List<Ligne> lignes) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet f = wb.createSheet("Rétablissements");
            CellStyle gras = wb.createCellStyle();
            Font police = wb.createFont();
            police.setBold(true);
            gras.setFont(police);
            String[] entetes = {"Date", "Statut", "Code PS", "Crédit", "N° membre", "Client", "État avant",
                    "Solde avant (GNF)", "État écrit", "Solde écrit (GNF)", "État relu", "Solde relu (GNF)",
                    "Échéances ouvertes", "Capital ouvert (GNF)", "Intérêts ouverts (GNF)", "Reste dû (GNF)",
                    "Refinancement levé", "Par", "Motif", "Erreur", "Annulé le", "Annulé par", "Motif du retour"};
            Row t = f.createRow(0);
            for (int i = 0; i < entetes.length; i++) {
                t.createCell(i).setCellValue(entetes[i]);
                t.getCell(i).setCellStyle(gras);
                f.setColumnWidth(i, (i == 5 || i == 18 || i == 19 || i == 22 ? 40 : 18) * 256);
            }
            int r = 1;
            for (Ligne l : lignes) {
                Row row = f.createRow(r++);
                int c = 0;
                row.createCell(c++).setCellValue(date(l.createdAt()));
                row.createCell(c++).setCellValue(l.statut());
                row.createCell(c++).setCellValue(l.codAgencia());
                row.createCell(c++).setCellValue(l.numCredito());
                row.createCell(c++).setCellValue(texte(l.codCliente()));
                row.createCell(c++).setCellValue(texte(l.nomCliente()));
                row.createCell(c++).setCellValue(texte(l.etatAvant()));
                nombre(row, c++, l.soldeAvant());
                row.createCell(c++).setCellValue(texte(l.etatEcrit()));
                nombre(row, c++, l.soldeEcrit());
                row.createCell(c++).setCellValue(texte(l.etatRelu()));
                nombre(row, c++, l.soldeRelu());
                row.createCell(c++).setCellValue(l.nbEcheances());
                nombre(row, c++, l.capitalOuvert());
                nombre(row, c++, l.interetsOuverts());
                nombre(row, c++, l.resteTotal());
                row.createCell(c++).setCellValue(l.refinancementLeve() ? "Oui" : "Non");
                row.createCell(c++).setCellValue(texte(l.parNom()));
                row.createCell(c++).setCellValue(texte(l.motif()));
                row.createCell(c++).setCellValue(texte(l.erreur()));
                row.createCell(c++).setCellValue(date(l.annuleAt()));
                row.createCell(c++).setCellValue(texte(l.annuleParNom()));
                row.createCell(c).setCellValue(texte(l.annuleMotif()));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new ApiException("Export Excel impossible : " + e.getMessage());
        }
    }

    private static void nombre(Row row, int c, BigDecimal v) {
        if (v != null) {
            row.createCell(c).setCellValue(v.doubleValue());
        }
    }

    private static String texte(String v) {
        return v == null ? "" : v;
    }

    private static String date(OffsetDateTime d) {
        return d == null ? "" : d.format(FMT);
    }
}
