package io.digiservices.ecreditservice.utils;

import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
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
import java.util.List;
import java.util.Map;

/**
 * Le classeur de l'apercu d'une reconstitution : le credit et ses controles, le plan actuel, le
 * plan reconstitue, et ce dernier aux colonnes de PR.PR_PLAN_PAGOS dans l'ordre de la table.
 *
 * <p>Les largeurs sont fixees a la main : aucune police n'est installee dans les images de
 * production, et {@code autoSizeColumn} y fait echouer tout l'export.</p>
 */
public final class ReconstitutionPlanExcelUtils {

    private static final DateTimeFormatter FMT_JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final String[] ENTETES_PLAN = {"N°", "Échéance", "État", "Jours", "Capital prévu", "Intérêts prévus",
            "Échéance prévue", "Capital restant dû", "Intérêts restants dus", "Capital restant après", "Payée le", "Reçu"};

    private ReconstitutionPlanExcelUtils() {
    }

    public static byte[] classeur(ReconstitutionPlanDto a) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle titre = gras(wb, (short) 14);
            CellStyle rubrique = gras(wb, (short) 11);
            CellStyle entete = entete(wb);
            CellStyle montant = wb.createCellStyle();
            montant.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle jour = wb.createCellStyle();
            jour.setDataFormat(wb.createDataFormat().getFormat("dd/mm/yyyy"));

            // ------------------------------------------------------------ 1. le credit et ses controles
            Sheet f = wb.createSheet("Contrôles");
            f.setColumnWidth(0, 36 * 256);
            f.setColumnWidth(1, 34 * 256);
            f.setColumnWidth(2, 120 * 256);
            ReconstitutionPlanDto.Credit c = a.getCredit();
            int r = 0;
            texte(f.createRow(r++), 0, "Reconstitution du plan du crédit " + c.getCodAgencia() + "/" + c.getNumCredito()
                    + " — aperçu, rien n'est écrit dans SAF", titre);
            texte(f.createRow(r++), 0, "SAF lu le " + (a.getLuLe() == null ? LocalDateTime.now() : a.getLuLe()).format(FMT_HEURE)
                    + ". " + a.getNbBloquants() + " contrôle(s) bloquant(s), " + a.getNbAttentions() + " point(s) d'attention.", null);
            r++;
            texte(f.createRow(r++), 0, "Le crédit", rubrique);
            r = paire(f, r, "Agence", c.getCodAgencia() + (c.getDesAgencia() == null ? "" : " " + c.getDesAgencia()));
            r = paire(f, r, "Membre", c.getCodCliente() + (c.getNomCliente() == null ? "" : " " + c.getNomCliente()));
            r = paire(f, r, "Produit", c.getTipCredito() + (c.getDesTipCredito() == null ? "" : " " + c.getDesTipCredito()));
            r = paire(f, r, "État (IND_ESTADO)", c.getIndEstado());
            r = paireMontant(f, r, "Montant (MON_CREDITO)", c.getMonCredito(), montant);
            r = paireMontant(f, r, "Solde (MON_SALDO)", c.getMonSaldo(), montant);
            r = paire(f, r, "Taux annuel (TASA_INTERES)", nombre(c.getTasaInteres()) + " %");
            r = paire(f, r, "Type d'échéance (TIP_CUOTA)", c.getTipCuota() + " : " + c.getTipCuotaLibelle());
            r = paire(f, r, "Calendrier (TIP_CALENDARIO)", c.getTipCalendario() + " : " + c.getCalendrierLibelle());
            r = paire(f, r, "Périodicité (PER_CUOTA)", c.getPerCuota());
            r = paire(f, r, "Ouverture (FEC_APERTURA)", jour(c.getFecApertura()));
            r = paire(f, r, "Terme (FEC_VENCIMIENTO)", jour(c.getFecVencimiento()));
            r = paire(f, r, "CANT_CUOTAS", c.getCantCuotas() == null ? "" : String.valueOf(c.getCantCuotas()));
            r = paire(f, r, "Échéances selon la durée du contrat",
                    a.getEcheancesSelonDuree() == null ? "non déductible" : String.valueOf(a.getEcheancesSelonDuree()));
            r = paire(f, r, "Échéances retenues", (a.getEcheancesRetenues() == null ? "" : a.getEcheancesRetenues())
                    + (a.getSource() == ReconstitutionPlanDto.Source.DUREE ? " (durée du contrat)" : " (CANT_CUOTAS)"));
            r = paire(f, r, "Différé", a.getDiffereMois() + " mois");
            ReconstitutionPlanDto.Remboursements rb = a.getRemboursements();
            r++;
            texte(f.createRow(r++), 0, "Ce qui a été remboursé", rubrique);
            r = paire(f, r, "Mouvements retenus", String.valueOf(rb.getNbMouvements()));
            r = paireMontant(f, r, "Capital des mouvements", rb.getCapitalDesMouvements(), montant);
            r = paireMontant(f, r, "Capital attendu (crédit - solde)", rb.getCapitalAttendu(), montant);
            r = paireMontant(f, r, "Intérêts des mouvements", rb.getInteretsDesMouvements(), montant);
            r++;
            texte(f.createRow(r++), 0, "Contrôles", rubrique);
            Row e = f.createRow(r++);
            texte(e, 0, "Contrôle", entete);
            texte(e, 1, "Niveau", entete);
            texte(e, 2, "Constat", entete);
            for (ReconstitutionPlanDto.Controle k : a.getControles()) {
                Row row = f.createRow(r++);
                texte(row, 0, k.getControle(), null);
                texte(row, 1, k.getNiveau(), null);
                texte(row, 2, k.getConstat(), null);
            }

            // ------------------------------------------------------------ 2 et 3. avant, apres
            plan(wb.createSheet("Avant"), "Le plan tel qu'il est dans SAF", a.getPlanActuel(), false, titre, entete, montant);
            plan(wb.createSheet("Après"), a.isCalculable()
                    ? "Le plan reconstitué, tel qu'il serait écrit"
                    : "Plan non calculé : un contrôle bloquant l'empêche", a.getPlanReconstitue(), true, titre, entete, montant);

            // ------------------------------------------------------------ 4. les colonnes de la table
            Sheet t = wb.createSheet("PR_PLAN_PAGOS");
            List<String> colonnes = a.getColonnes();
            Row et = t.createRow(0);
            for (int i = 0; i < colonnes.size(); i++) {
                texte(et, i, colonnes.get(i), entete);
                t.setColumnWidth(i, 20 * 256);
            }
            int rt = 1;
            for (Map<String, String> l : a.getLignesCompletes()) {
                Row row = t.createRow(rt++);
                for (int i = 0; i < colonnes.size(); i++) {
                    String col = colonnes.get(i);
                    String v = l.get(col);
                    if (v == null) {
                        continue;
                    }
                    String type = a.getTypesColonnes().get(col);
                    Cell cell = row.createCell(i);
                    if (PlanCreditSafDto.TYPE_NOMBRE.equals(type) && ReconstitutionPlanCalculateur.nombre(l, col) != null) {
                        cell.setCellValue(ReconstitutionPlanCalculateur.nombre(l, col).doubleValue());
                    } else if (PlanCreditSafDto.TYPE_DATE.equals(type) && ReconstitutionPlanCalculateur.date(l, col) != null) {
                        cell.setCellValue(ReconstitutionPlanCalculateur.date(l, col));
                        cell.setCellStyle(jour);
                    } else {
                        cell.setCellValue(v);
                    }
                }
            }

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void plan(Sheet f, String titreFeuille, List<ReconstitutionPlanDto.Ligne> lignes, boolean apres,
                             CellStyle titre, CellStyle entete, CellStyle montant) {
        int[] largeurs = {6, 13, 7, 7, 18, 18, 18, 20, 20, 22, 13, 18, 20, 20, 16};
        for (int i = 0; i < largeurs.length; i++) {
            f.setColumnWidth(i, largeurs[i] * 256);
        }
        texte(f.createRow(0), 0, titreFeuille, titre);
        Row e = f.createRow(2);
        for (int i = 0; i < ENTETES_PLAN.length; i++) {
            texte(e, i, ENTETES_PLAN[i], entete);
        }
        if (apres) {
            texte(e, 12, "Capital remboursé", entete);
            texte(e, 13, "Intérêts remboursés", entete);
            texte(e, 14, "Action", entete);
        }
        int r = 3;
        for (ReconstitutionPlanDto.Ligne l : lignes) {
            Row row = f.createRow(r++);
            if (l.getNumCuota() != null) {
                row.createCell(0).setCellValue(l.getNumCuota());
            }
            texte(row, 1, jour(l.getFecCuota()), null);
            texte(row, 2, l.getIndEstado(), null);
            if (l.getDiaInt() != null) {
                row.createCell(3).setCellValue(l.getDiaInt().doubleValue());
            }
            montant(row, 4, l.getMonPrincipal(), montant);
            montant(row, 5, l.getMonInt(), montant);
            montant(row, 6, l.getMonCuota(), montant);
            montant(row, 7, l.getSalPrincipal(), montant);
            montant(row, 8, l.getSalInt(), montant);
            montant(row, 9, l.getSalCredito(), montant);
            texte(row, 10, jour(l.getFecCancelacion()), null);
            texte(row, 11, l.getNumRecibo(), null);
            if (apres) {
                montant(row, 12, l.getCapitalRembourse(), montant);
                montant(row, 13, l.getInteretsRembourses(), montant);
                texte(row, 14, libelleAction(l), null);
            }
        }
    }

    private static String libelleAction(ReconstitutionPlanDto.Ligne l) {
        if (l.getAction() == null) {
            return "";
        }
        return switch (l.getAction()) {
            case "AJOUTEE" -> "Ajoutée";
            case "LIGNE_0_CREEE" -> "Ligne 0 créée";
            case "LIGNE_0" -> l.isModifiee() ? "Ligne 0 modifiée" : "Ligne 0 inchangée";
            default -> l.isModifiee() ? "Modifiée" : "Inchangée";
        };
    }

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
