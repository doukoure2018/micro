package io.digiservices.ecreditservice.utils;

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
import java.util.List;
import java.util.Map;

/**
 * Le classeur du suivi des lots de corrections (V230) : l'avancement du niveau affiche, les
 * points de service a interpeller, les agences sans import, le stock ancien hors lot.
 *
 * <p>Largeurs par {@link ExcelLargeurs#ajuster} : {@code autoSizeColumn} echoue en production
 * (aucune police dans l'image).</p>
 */
public final class CorrectionLotExcelUtils {

    private CorrectionLotExcelUtils() {
    }

    private static final String[][] AVANCEMENT = {
            {"libelle", "Niveau"}, {"importees", "Importées"}, {"aCorriger", "À corriger"},
            {"aValider", "Corrigées, à valider"}, {"rejetees", "Rejetées, à reprendre"},
            {"validees", "Validées dans SAF"}, {"ecartees", "Écartées"}, {"restantes", "Restantes"},
            {"avancement", "Avancement (%)"}, {"jours", "Jours depuis l'import"}, {"rythme", "Rythme (validées / jour, 7 j)"},
            {"finPrevue", "Fin prévue"}, {"etat", "État"}};
    private static final String[][] A_INTERPELLER = {
            {"delegation", "Délégation"}, {"agence", "Agence"}, {"pointVente", "Point de service"}, {"codePs", "Code"},
            {"jours", "Jours depuis l'import"}, {"restantes", "Restantes"}, {"importees", "Importées"},
            {"validees7j", "Validées en 7 j"}, {"etat", "État"}, {"agents", "Agents"}};
    private static final String[][] SANS_IMPORT = {
            {"delegation", "Délégation"}, {"agence", "Agence"}, {"dernierImport", "Dernier import"},
            {"joursDepuis", "Jours depuis"}};
    private static final String[][] SCORE_DA = {
            {"delegation", "Délégation"}, {"agence", "Agence"}, {"daNom", "Directeur d'agence"},
            {"stockReference", "Stock SAF (référence)"}, {"stockActuel", "Stock SAF (dernier)"},
            {"importees", "Importées"}, {"couverturePct", "Couverture (%)"},
            {"validees", "Validées SAF"}, {"assainissementPct", "Assainissement (%)"},
            {"delaiPondere", "Délai pondéré (j)"}, {"aValider", "À valider par le DA"}, {"aValiderAgeMax", "Attente max (j)"},
            {"reactivitePct", "Réactivité (%)"}, {"qualitePct", "Refusées + déjà conformes (%)"},
            {"lots", "Lots"}, {"tailleMediane", "Taille médiane"}, {"signalPetitsLots", "Signal petits lots"},
            {"ptsAssainissement", "Pts assainissement"}, {"ptsCouverture", "Pts couverture"}, {"ptsDelai", "Pts délai"},
            {"ptsReactivite", "Pts réactivité"}, {"ptsQualite", "Pts qualité"},
            {"score", "Score /100"}, {"classe", "Classe"}, {"motifNonNote", "Non noté : motif"}};
    private static final String[][] HORS_LOT = {
            {"libelle", "Niveau"}, {"enAttente", "En attente de validation"}, {"rejetees", "Rejetées, à reprendre"},
            {"ageMoyen", "Âge moyen (jours)"}, {"plusDe30Jours", "De plus de 30 jours"}};

    @SuppressWarnings("unchecked")
    public static byte[] classeur(Map<String, Object> suivi, String titre) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle entete = wb.createCellStyle();
            Font gras = wb.createFont();
            gras.setBold(true);
            entete.setFont(gras);
            entete.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            entete.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle fort = wb.createCellStyle();
            fort.setFont(gras);

            List<Map<String, Object>> lignes = new java.util.ArrayList<>((List<Map<String, Object>>) suivi.get("lignes"));
            Map<String, Object> total = new java.util.LinkedHashMap<>((Map<String, Object>) suivi.get("total"));
            total.put("libelle", "TOTAL");
            lignes.add(total);
            feuille(wb, entete, fort, "Avancement", titre, AVANCEMENT, lignes);
            feuille(wb, entete, fort, "À interpeller", "Points de service des lots ouverts où il reste des fiches, du plus ancien au plus récent",
                    A_INTERPELLER, (List<Map<String, Object>>) suivi.get("aInterpeller"));
            feuille(wb, entete, fort, "Agences sans import", "Agences sans lot ouvert ni import récent",
                    SANS_IMPORT, (List<Map<String, Object>>) suivi.get("agencesSansImport"));
            feuille(wb, entete, fort, "Hors lot", "Corrections en attente ou rejetées qui ne viennent d'aucun lot ouvert",
                    HORS_LOT, (List<Map<String, Object>>) suivi.get("horsLot"));
            Map<String, Object> scoreDa = (Map<String, Object>) suivi.get("scoreDa");
            if (scoreDa != null && scoreDa.get("lignes") != null) {
                feuille(wb, entete, fort, "Directeurs d'agence", "Score des directeurs d'agence sur les corrections, en fiches rapportées au stock SAF"
                        + (scoreDa.get("jour") == null ? "" : " — calcul du " + scoreDa.get("jour")),
                        SCORE_DA, (List<Map<String, Object>>) scoreDa.get("lignes"));
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void feuille(Workbook wb, CellStyle entete, CellStyle fort, String nom, String titre,
                                String[][] colonnes, List<Map<String, Object>> lignes) {
        Sheet f = wb.createSheet(nom);
        Cell t = f.createRow(0).createCell(0);
        t.setCellValue(titre);
        t.setCellStyle(fort);
        Row e = f.createRow(2);
        for (int c = 0; c < colonnes.length; c++) {
            Cell cellule = e.createCell(c);
            cellule.setCellValue(colonnes[c][1]);
            cellule.setCellStyle(entete);
        }
        int r = 3;
        for (Map<String, Object> l : lignes == null ? List.<Map<String, Object>>of() : lignes) {
            Row ligne = f.createRow(r++);
            for (int c = 0; c < colonnes.length; c++) {
                Object v = l.get(colonnes[c][0]);
                Cell cellule = ligne.createCell(c);
                if (v instanceof Number n) {
                    cellule.setCellValue(n.doubleValue());
                } else if (v instanceof Boolean b) {
                    cellule.setCellValue(b ? "oui" : "non");
                } else if (v != null) {
                    String s = "etat".equals(colonnes[c][0]) ? libelleEtat(String.valueOf(v)) : String.valueOf(v);
                    cellule.setCellValue(s.length() > 19 && s.charAt(10) == ' ' ? s.substring(0, 10) : s);
                }
            }
        }
        f.createFreezePane(0, 3);
        ExcelLargeurs.ajuster(f, colonnes.length);
    }

    static String libelleEtat(String etat) {
        return switch (etat) {
            case "CRITIQUE" -> "Critique";
            case "EN_RETARD" -> "En retard";
            case "A_SURVEILLER" -> "À surveiller";
            case "TERMINE" -> "Terminé";
            case "PAS_D_IMPORT" -> "Pas d'import";
            case "A_L_HEURE" -> "À l'heure";
            default -> etat;
        };
    }
}
