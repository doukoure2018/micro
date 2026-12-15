package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.CompteurDto;
import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.LigneDto;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Le classeur des credits clotures avec reste du : la feuille de travail des regularisations.
 *
 * <p>Quatre feuilles, comme celui des comptes mal adosses : le detail d'abord, puis les synthèses
 * par nature, par point de service et par usager de saisie. Les largeurs passent par
 * {@link ExcelLargeurs} : {@code autoSizeColumn} casse l'export en production (aucune police).</p>
 */
public final class CreditClotureResteDuExcelUtils {

    private CreditClotureResteDuExcelUtils() {
    }

    private static final DateTimeFormatter FMT_JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    public static byte[] classeur(List<LigneDto> lignes, List<CompteurDto> parFamille,
                                  List<CompteurDto> parAgence, List<CompteurDto> parUsager,
                                  long totalStock) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);

            Sheet f = wb.createSheet("Crédits");
            int r = titre(f, st, lignes.size() + " crédit(s) clôturé(s) avec reste dû",
                    "Stock complet : " + totalStock + " crédit(s) ouverts dans le journal. SAF a clôturé ces crédits "
                            + "lors d'un paiement qui ne couvrait pas la somme due. Le reste ne somme que les échéances "
                            + "encore ouvertes. La régularisation se fait dans SAF : digi lit la base, il n'y écrit pas.");
            String[] entetes = {"Point de service", "Code PS", "Crédit", "Client", "N° membre",
                    "Nature", "Montant du crédit (GNF)", "Clôturé le", "Échéances ouvertes",
                    "Reste capital (GNF)", "Reste intérêts (GNF)", "Reste autres (GNF)", "Reste total (GNF)",
                    "Capital payé (GNF)", "Paiements", "Dernière opération", "Date dernière op.",
                    "Montant dernière op. (GNF)", "Prélèvement dû (GNF)", "Prélèvement payé (GNF)",
                    "Prélèvement partiel", "Compte de remboursement", "Solde du compte (GNF)",
                    "Récupérable sur le compte", "Crédit suivant",
                    "Saisi par (code)", "Saisi par (nom)", "Agent (code)", "Agent (nom)", "Détecté le",
                    "À traiter", "Prise en charge par", "Depuis (jours)", "Commentaire"};
            r = entetes(f, st, r, entetes);
            for (LigneDto l : lignes) {
                Row row = f.createRow(r++);
                int c = 0;
                cel(row, c++, l.getDesAgencia(), null);
                cel(row, c++, l.getCodAgencia(), null);
                nombre(row, c++, l.getNumCredito());
                cel(row, c++, l.getNomCliente(), null);
                cel(row, c++, l.getCodCliente(), null);
                cel(row, c++, l.getFamilleLibelle(), st.alerte);
                montant(row, c++, l.getMonCredito(), st.montant);
                cel(row, c++, jour(l.getFecCancelacion()), null);
                nombre(row, c++, l.getNbEcheances());
                montant(row, c++, l.getResteCapital(), st.montant);
                montant(row, c++, l.getResteInterets(), st.montant);
                montant(row, c++, l.getResteAutres(), st.montant);
                montant(row, c++, l.getResteTotal(), st.montant);
                montant(row, c++, l.getCapitalPaye(), st.montant);
                nombre(row, c++, l.getNbPaiements());
                cel(row, c++, l.getLibelleDerniereOp(), null);
                cel(row, c++, jour(l.getDateDerniereOp()), null);
                montant(row, c++, l.getMontantDerniereOp(), st.montant);
                montant(row, c++, l.getPrelevementDu(), st.montant);
                montant(row, c++, l.getPrelevementPaye(), st.montant);
                cel(row, c++, l.isPrelevementPartiel() ? "Oui" : "Non", null);
                cel(row, c++, l.getIdCuenta(), null);
                montant(row, c++, l.getSoldeCompteRemb(), st.montant);
                cel(row, c++, l.isRecuperableSurCompte() ? "Oui" : "Non", l.isRecuperableSurCompte() ? st.vert : null);
                nombre(row, c++, l.getCreditSuivant());
                cel(row, c++, l.getSaisiPar(), null);
                cel(row, c++, l.getNomSaisiPar(), null);
                cel(row, c++, l.getAgentCredit(), null);
                cel(row, c++, l.getNomAgentCredit(), null);
                cel(row, c++, heure(l.getDetecteAt()), null);
                cel(row, c++, l.isEstATraiter() ? "Oui" : "Non", null);
                cel(row, c++, l.getTraitePar(), null);
                nombre(row, c++, l.getJoursDepuisPriseEnCharge());
                cel(row, c, l.getCommentaire(), null);
            }
            ExcelLargeurs.ajuster(f, entetes.length);

            feuilleSynthese(wb, st, "Par nature", "Nature", parFamille,
                    "Les cinq natures. Le refinancement probable et le plan non mis à jour ne déclenchent pas "
                            + "de courriel ; les intérêts seuls, seulement au-delà du seuil d'alerte.");
            feuilleSynthese(wb, st, "Par point de service", "Point de service", parAgence,
                    "Les points de service au plus gros reste dû en premier.");
            feuilleSynthese(wb, st, "Par usager de saisie", "Usager SAF", parUsager,
                    "L'usager qui a saisi le crédit dans SAF.");

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void feuilleSynthese(Workbook wb, Styles st, String nom, String colonne,
                                        List<CompteurDto> lignes, String sous) {
        Sheet f = wb.createSheet(nom);
        int r = titre(f, st, nom, sous);
        String[] entetes = {colonne, "Crédits", "À traiter", "Récupérables sur le compte",
                "Reste dû (GNF)", "dont capital (GNF)"};
        r = entetes(f, st, r, entetes);
        for (CompteurDto c : lignes) {
            Row row = f.createRow(r++);
            cel(row, 0, c.getLibelle(), null);
            nombre(row, 1, c.getNb());
            nombre(row, 2, c.getNbATraiter());
            nombre(row, 3, c.getNbRecuperables());
            montant(row, 4, c.getResteTotal(), st.montant);
            montant(row, 5, c.getResteCapital(), st.montant);
        }
        ExcelLargeurs.ajuster(f, entetes.length);
    }

    // ------------------------------------------------------------------ interne

    private static int titre(Sheet f, Styles st, String titre, String sous) {
        Row r0 = f.createRow(0);
        cel(r0, 0, titre, st.titre);
        Row r1 = f.createRow(1);
        cel(r1, 0, sous, null);
        return 3;
    }

    private static int entetes(Sheet f, Styles st, int r, String[] noms) {
        Row row = f.createRow(r);
        for (int i = 0; i < noms.length; i++) {
            cel(row, i, noms[i], st.entete);
        }
        return r + 1;
    }

    private static void cel(Row row, int col, String v, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(v == null ? "" : v);
        if (style != null) {
            c.setCellStyle(style);
        }
    }

    private static void nombre(Row row, int col, Number v) {
        Cell c = row.createCell(col);
        if (v != null) {
            c.setCellValue(v.doubleValue());
        }
    }

    private static void montant(Row row, int col, BigDecimal v, CellStyle style) {
        Cell c = row.createCell(col);
        if (v != null) {
            c.setCellValue(v.doubleValue());
        }
        c.setCellStyle(style);
    }

    private static String jour(LocalDate d) {
        return d == null ? "" : d.format(FMT_JOUR);
    }

    private static String heure(OffsetDateTime d) {
        return d == null ? "" : d.format(FMT_HEURE);
    }

    private static final class Styles {
        final CellStyle titre, entete, montant, alerte, vert;

        Styles(Workbook wb) {
            Font gras = wb.createFont();
            gras.setBold(true);
            Font grand = wb.createFont();
            grand.setBold(true);
            grand.setFontHeightInPoints((short) 13);

            titre = wb.createCellStyle();
            titre.setFont(grand);

            entete = wb.createCellStyle();
            entete.setFont(gras);
            entete.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            entete.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            entete.setBorderBottom(BorderStyle.THIN);

            montant = wb.createCellStyle();
            montant.setDataFormat(wb.createDataFormat().getFormat("#,##0"));

            Font rouge = wb.createFont();
            rouge.setBold(true);
            rouge.setColor(IndexedColors.DARK_RED.getIndex());
            alerte = wb.createCellStyle();
            alerte.setFont(rouge);

            Font fontVert = wb.createFont();
            fontVert.setBold(true);
            fontVert.setColor(IndexedColors.GREEN.getIndex());
            vert = wb.createCellStyle();
            vert.setFont(fontVert);
        }
    }
}
