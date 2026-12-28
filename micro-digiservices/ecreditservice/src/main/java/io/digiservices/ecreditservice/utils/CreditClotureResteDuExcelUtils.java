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

    /**
     * Le classeur du second volet (V244) : les credits vivants dont le solde n'a plus d'echeance.
     * Memes quatre feuilles ; les colonnes disent le solde SAF, ce que le plan appelle encore, et
     * l'etat du plan.
     */
    public static byte[] classeurSansEcheancier(List<LigneDto> lignes, List<CompteurDto> parFamille,
                                                List<CompteurDto> parAgence, List<CompteurDto> parUsager,
                                                long totalStock) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);

            Sheet f = wb.createSheet("Crédits");
            int r = titre(f, st, lignes.size() + " crédit(s) vivant(s) sans échéancier",
                    "Stock complet : " + totalStock + " crédit(s) ouverts dans le journal. Ces crédits sont vivants "
                            + "dans SAF (état D) et portent un solde, mais leur plan de paiement n'a plus rien à appeler. "
                            + "Capital sans échéance = solde SAF moins capital des échéances ouvertes. "
                            + "La régularisation se fait dans SAF.");
            String[] entetes = {"Point de service", "Code PS", "Crédit", "Client", "N° membre",
                    "Nature", "Montant du crédit (GNF)", "Solde SAF (GNF)", "Capital des échéances ouvertes (GNF)",
                    "Capital sans échéance (GNF)", "Lignes du plan", "Échéances prévues", "Échéances ouvertes",
                    "Dernière échéance", "Dernière fermeture", "Ouvert le", "Terme",
                    "Capital payé (GNF)", "Paiements", "Dernière opération", "Date dernière op.",
                    "Montant dernière op. (GNF)", "Prélèvement dû (GNF)", "Prélèvement payé (GNF)",
                    "Compte de remboursement", "Solde du compte (GNF)", "Couvert par le compte",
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
                montant(row, c++, l.getMonSaldo(), st.montant);
                montant(row, c++, l.getCapitalOuvert(), st.montant);
                montant(row, c++, l.getResteCapital(), st.montant);
                nombre(row, c++, l.getNbLignesPlan());
                nombre(row, c++, l.getNbEcheancesPrevues());
                nombre(row, c++, l.getNbEcheances());
                cel(row, c++, jour(l.getDerniereEcheance()), null);
                cel(row, c++, jour(l.getDerniereFermeture()), null);
                cel(row, c++, jour(l.getFecApertura()), null);
                cel(row, c++, jour(l.getFecVencimiento()), null);
                montant(row, c++, l.getCapitalPaye(), st.montant);
                nombre(row, c++, l.getNbPaiements());
                cel(row, c++, l.getLibelleDerniereOp(), null);
                cel(row, c++, jour(l.getDateDerniereOp()), null);
                montant(row, c++, l.getMontantDerniereOp(), st.montant);
                montant(row, c++, l.getPrelevementDu(), st.montant);
                montant(row, c++, l.getPrelevementPaye(), st.montant);
                cel(row, c++, l.getIdCuenta(), null);
                montant(row, c++, l.getSoldeCompteRemb(), st.montant);
                cel(row, c++, l.isRecuperableSurCompte() ? "Oui" : "Non", l.isRecuperableSurCompte() ? st.vert : null);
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

            String[] colonnes = {"Crédits", "À traiter", "Couverts par le compte",
                    "Capital sans échéance (GNF)", "Solde SAF (GNF)"};
            feuilleSynthese(wb, st, "Par nature", "Nature", parFamille,
                    "Les cinq natures. « Payé mais non soldé » ne déclenche pas de courriel : le crédit est payé, "
                            + "c'est le solde affiché par SAF qui reste à corriger.", colonnes, true);
            feuilleSynthese(wb, st, "Par point de service", "Point de service", parAgence,
                    "Les points de service au plus gros capital sans échéance en premier.", colonnes, true);
            feuilleSynthese(wb, st, "Par usager de saisie", "Usager SAF", parUsager,
                    "L'usager qui a saisi le crédit dans SAF.", colonnes, true);

            wb.write(out);
            return out.toByteArray();
        }
    }

    /**
     * Le classeur du troisieme volet (V245) : les credits clos dont le capital decaisse n'a pas
     * ete encaisse en totalite. Memes quatre feuilles ; les colonnes mettent en regard ce qui a
     * ete decaisse et ce que chacun des deux temoins de SAF montre encaisse.
     */
    public static byte[] classeurCapitalNonEncaisse(List<LigneDto> lignes, List<CompteurDto> parFamille,
                                                    List<CompteurDto> parAgence, List<CompteurDto> parUsager,
                                                    long totalStock) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);

            Sheet f = wb.createSheet("Crédits");
            int r = titre(f, st, lignes.size() + " crédit(s) clos, capital non encaissé",
                    "Stock complet : " + totalStock + " crédit(s) ouverts dans le journal. Ces crédits sont clos "
                            + "dans SAF et leur plan n'a plus d'échéance ouverte, mais le capital décaissé n'apparaît "
                            + "encaissé en totalité ni dans les reçus ni dans les mouvements. Capital non encaissé = "
                            + "montant décaissé moins le plus grand des deux totaux. À vérifier sur pièces.");
            String[] entetes = {"Point de service", "Code PS", "Crédit", "Client", "N° membre",
                    "Nature", "Montant décaissé (GNF)", "Capital des reçus (GNF)",
                    "Capital des mouvements (GNF)", "Capital non encaissé (GNF)",
                    "Capital resté au plan fermé (GNF)", "Reçus", "Dernier reçu", "Type du dernier reçu",
                    "Clôturé le", "Ouvert le", "Terme", "Échéances prévues", "Lignes du plan",
                    "Dernière échéance", "Dernière fermeture", "Crédit suivant",
                    "Dernière opération", "Date dernière op.", "Montant dernière op. (GNF)",
                    "Compte de remboursement", "Solde du compte (GNF)", "Couvert par le compte",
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
                cel(row, c++, l.getFamilleLibelle(), l.isEstATraiter() ? st.alerte : null);
                montant(row, c++, l.getMonDecaisse(), st.montant);
                montant(row, c++, l.getCapitalPaye(), st.montant);
                montant(row, c++, l.getCapitalMouvements(), st.montant);
                montant(row, c++, l.getResteCapital(), st.montant);
                montant(row, c++, l.getCapitalPlanFerme(), st.montant);
                nombre(row, c++, l.getNbPaiements());
                cel(row, c++, jour(l.getDernierRecu()), null);
                cel(row, c++, l.getLibelleDernierRecu(), null);
                cel(row, c++, jour(l.getFecCancelacion()), null);
                cel(row, c++, jour(l.getFecApertura()), null);
                cel(row, c++, jour(l.getFecVencimiento()), null);
                nombre(row, c++, l.getNbEcheancesPrevues());
                nombre(row, c++, l.getNbLignesPlan());
                cel(row, c++, jour(l.getDerniereEcheance()), null);
                cel(row, c++, jour(l.getDerniereFermeture()), null);
                nombre(row, c++, l.getCreditSuivant());
                cel(row, c++, l.getLibelleDerniereOp(), null);
                cel(row, c++, jour(l.getDateDerniereOp()), null);
                montant(row, c++, l.getMontantDerniereOp(), st.montant);
                cel(row, c++, l.getIdCuenta(), null);
                montant(row, c++, l.getSoldeCompteRemb(), st.montant);
                cel(row, c++, l.isRecuperableSurCompte() ? "Oui" : "Non", l.isRecuperableSurCompte() ? st.vert : null);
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

            // Meme forme que le premier volet : la 4e colonne est le capital non encaisse, la 5e
            // le repete (ce volet ne porte que du capital), d'ou les intitules.
            String[] colonnes = {"Crédits", "À traiter", "Couverts par le compte",
                    "Capital non encaissé (GNF)", "dont capital (GNF)"};
            feuilleSynthese(wb, st, "Par nature", "Nature", parFamille,
                    "Les quatre natures. « Refinancement probable » ne déclenche pas de courriel : le capital a "
                            + "probablement été repris dans un nouveau crédit.", colonnes, false);
            feuilleSynthese(wb, st, "Par point de service", "Point de service", parAgence,
                    "Les points de service au plus gros capital non encaissé en premier.", colonnes, false);
            feuilleSynthese(wb, st, "Par usager de saisie", "Usager SAF", parUsager,
                    "L'usager qui a saisi le crédit dans SAF.", colonnes, false);

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void feuilleSynthese(Workbook wb, Styles st, String nom, String colonne,
                                        List<CompteurDto> lignes, String sous) {
        feuilleSynthese(wb, st, nom, colonne, lignes, sous, new String[]{"Crédits", "À traiter",
                "Récupérables sur le compte", "Reste dû (GNF)", "dont capital (GNF)"}, false);
    }

    /**
     * @param sans vrai pour le second volet : la derniere colonne est le solde SAF cumule, le
     *             reste du se limitant au capital sans echeance
     */
    private static void feuilleSynthese(Workbook wb, Styles st, String nom, String colonne,
                                        List<CompteurDto> lignes, String sous, String[] colonnes,
                                        boolean sans) {
        Sheet f = wb.createSheet(nom);
        int r = titre(f, st, nom, sous);
        String[] entetes = new String[colonnes.length + 1];
        entetes[0] = colonne;
        System.arraycopy(colonnes, 0, entetes, 1, colonnes.length);
        r = entetes(f, st, r, entetes);
        for (CompteurDto c : lignes) {
            Row row = f.createRow(r++);
            cel(row, 0, c.getLibelle(), null);
            nombre(row, 1, c.getNb());
            nombre(row, 2, c.getNbATraiter());
            nombre(row, 3, c.getNbRecuperables());
            montant(row, 4, c.getResteTotal(), st.montant);
            montant(row, 5, sans ? c.getSoldeSaf() : c.getResteCapital(), st.montant);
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
