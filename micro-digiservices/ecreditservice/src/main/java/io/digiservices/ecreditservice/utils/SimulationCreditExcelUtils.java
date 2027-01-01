package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Le classeur d'une simulation de crédit : les paramètres, les chiffres clés, l'échéancier et
 * les repères de saisie dans SAF, sur une seule feuille.
 *
 * <p>Les largeurs sont fixées à la main : aucune police n'est installée dans les images de
 * production, et {@code autoSizeColumn} y fait échouer tout l'export.</p>
 */
public final class SimulationCreditExcelUtils {

    private static final DateTimeFormatter FMT_JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int[] LARGEURS = {30, 16, 10, 20, 18, 18, 20, 20};

    private SimulationCreditExcelUtils() {
    }

    public static byte[] classeur(SimulationCreditDto s, String auteur) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet f = wb.createSheet("Simulation");
            CellStyle titre = gras(wb, (short) 14);
            CellStyle rubrique = gras(wb, (short) 11);
            CellStyle entete = entete(wb);
            CellStyle montant = wb.createCellStyle();
            montant.setDataFormat(wb.createDataFormat().getFormat("#,##0"));
            CellStyle montantGras = wb.createCellStyle();
            montantGras.cloneStyleFrom(montant);
            Font fGras = wb.createFont();
            fGras.setBold(true);
            montantGras.setFont(fGras);

            int r = 0;
            texte(f.createRow(r++), 0, "Simulation de crédit — non contractuelle", titre);
            texte(f.createRow(r++), 0, "Établie le " + LocalDateTime.now().format(FMT_HEURE)
                    + (auteur == null || auteur.isBlank() ? "" : " par " + auteur)
                    + ". Les montants définitifs sont ceux du contrat mis en place dans SAF.", null);
            r++;

            texte(f.createRow(r++), 0, "Paramètres", rubrique);
            r = paire(f, r, "Type de crédit", s.getLibelleProduit() == null ? "Saisie libre"
                    : s.getTypeCredit() + " — " + s.getLibelleProduit());
            r = paireMontant(f, r, "Montant (GNF)", s.getMontant(), montant);
            r = paire(f, r, "Taux", nombre(s.getTauxAnnuel()) + " % l'an, soit " + nombre(s.getTauxMensuel()) + " % par mois");
            r = paire(f, r, "Durée totale", s.getDureeMois() + " mois, dont " + s.getDiffereMois() + " de différé");
            r = paire(f, r, "Périodicité", s.getPeriodiciteLibelle() + " — " + s.getNombreEcheances() + " échéance(s)");
            r = paire(f, r, "Mise en place", jour(s.getMiseEnPlace()));
            r = paire(f, r, "Mode de remboursement", s.getModeLibelle());
            r = paire(f, r, "Base de calcul", s.getBaseLibelle());
            if (s.getEcheanceSupportable() != null) {
                r = paireMontant(f, r, "Échéance supportable déclarée (GNF)", s.getEcheanceSupportable(), montant);
            }
            r++;

            texte(f.createRow(r++), 0, "Chiffres clés", rubrique);
            r = paireMontant(f, r, "Échéance la plus élevée (GNF)", s.getEcheanceMax(), montantGras);
            r = paireMontant(f, r, "Total des intérêts (GNF)", s.getTotalInterets(), montant);
            r = paireMontant(f, r, "Total à rembourser (GNF)", s.getTotalARembourser(), montant);
            r = paire(f, r, "Intérêts rapportés au montant", nombre(s.getCoutPourcent()) + " %");
            r++;

            if (s.getFrais() != null && !s.getFrais().isEmpty()) {
                texte(f.createRow(r++), 0, "Frais retenus à l'ouverture", rubrique);
                for (SimulationCreditDto.Frais fr : s.getFrais()) {
                    r = paireMontant(f, r, fr.getLibelle() + (fr.getTauxPourcent() == null ? ""
                            : " — " + nombre(fr.getTauxPourcent()) + " %") + " (GNF)", fr.getMontant(), montant);
                }
                r = paireMontant(f, r, "Total des frais (GNF)", s.getTotalFrais(), montantGras);
                r = paireMontant(f, r, "Montant reçu par le membre (GNF)", s.getMontantNet(), montantGras);
                r = paireMontant(f, r, "Coût du crédit : intérêts + frais (GNF)", s.getCoutTotal(), montantGras);
                r++;
            }

            if (s.getAlertes() != null && !s.getAlertes().isEmpty()) {
                texte(f.createRow(r++), 0, "Points d'attention", rubrique);
                for (String alerte : s.getAlertes()) {
                    texte(f.createRow(r++), 0, alerte, null);
                }
                r++;
            }

            texte(f.createRow(r++), 0, "Échéancier", rubrique);
            String[] colonnes = {"N°", "Date", "Jours", "Capital restant avant", "Capital", "Intérêts",
                    "Échéance", "Capital restant après"};
            Row lEntete = f.createRow(r++);
            for (int c = 0; c < colonnes.length; c++) {
                texte(lEntete, c, colonnes[c], entete);
            }
            for (SimulationCreditDto.Ligne l : s.getLignes()) {
                Row row = f.createRow(r++);
                row.createCell(0).setCellValue(l.getNumero());
                texte(row, 1, jour(l.getDateEcheance()), null);
                row.createCell(2).setCellValue(l.getJours());
                montant(row, 3, l.getCapitalRestantAvant(), montant);
                montant(row, 4, l.getCapital(), montant);
                montant(row, 5, l.getInteret(), montant);
                montant(row, 6, l.getMontant(), montant);
                montant(row, 7, l.getCapitalRestantApres(), montant);
            }
            Row total = f.createRow(r++);
            texte(total, 0, "Total", rubrique);
            montant(total, 4, s.getTotalCapital(), montantGras);
            montant(total, 5, s.getTotalInterets(), montantGras);
            montant(total, 6, s.getTotalARembourser(), montantGras);
            r++;

            SimulationCreditDto.ReperesSaf saf = s.getReperesSaf();
            texte(f.createRow(r++), 0, "Repères pour la saisie dans SAF", rubrique);
            r = paire(f, r, "Durée (PLAZO_CREDITO)", saf.getPlazoCreditoJours() + " jours");
            r = paire(f, r, "Nombre d'échéances (CANT_CUOTAS)", String.valueOf(saf.getCantCuotas()));
            r = paire(f, r, "Périodicité (PER_CUOTA)", saf.getPerCuota());
            r = paire(f, r, "Taux annuel (TASA_INTERES)", nombre(saf.getTasaInteresAnnuelle()) + " %");
            r = paire(f, r, "Type de calendrier (TIP_CALENDARIO)", String.valueOf(saf.getTipCalendario()));
            r = paire(f, r, "Type d'échéance (TIP_CUOTA)", saf.getTipCuota());
            paire(f, r, "Début du plan (FEC_INICIO_PLAN)", jour(saf.getFecInicioPlan()));

            for (int c = 0; c < LARGEURS.length; c++) {
                f.setColumnWidth(c, LARGEURS[c] * 256);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ interne

    private static int paire(Sheet f, int r, String libelle, String valeur) {
        Row row = f.createRow(r);
        texte(row, 0, libelle, null);
        texte(row, 1, valeur, null);
        return r + 1;
    }

    private static int paireMontant(Sheet f, int r, String libelle, BigDecimal valeur, CellStyle style) {
        Row row = f.createRow(r);
        texte(row, 0, libelle, null);
        montant(row, 1, valeur, style);
        return r + 1;
    }

    private static void texte(Row row, int col, String v, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(v == null ? "" : v);
        if (style != null) {
            c.setCellStyle(style);
        }
    }

    private static void montant(Row row, int col, BigDecimal v, CellStyle style) {
        Cell c = row.createCell(col);
        if (v != null) {
            c.setCellValue(v.doubleValue());
        }
        c.setCellStyle(style);
    }

    private static CellStyle gras(Workbook wb, short taille) {
        Font police = wb.createFont();
        police.setBold(true);
        police.setFontHeightInPoints(taille);
        CellStyle style = wb.createCellStyle();
        style.setFont(police);
        return style;
    }

    private static CellStyle entete(Workbook wb) {
        Font police = wb.createFont();
        police.setBold(true);
        CellStyle style = wb.createCellStyle();
        style.setFont(police);
        style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setBorderBottom(BorderStyle.THIN);
        style.setAlignment(HorizontalAlignment.CENTER);
        return style;
    }

    private static String jour(LocalDate d) {
        return d == null ? "" : d.format(FMT_JOUR);
    }

    private static String nombre(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
