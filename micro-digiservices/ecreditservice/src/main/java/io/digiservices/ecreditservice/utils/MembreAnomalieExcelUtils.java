package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Groupe;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.LigneSuivi;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Situation;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Le classeur des membres en anomalie : la liste retenue par le filtre de l'ecran, puis les
 * syntheses par point de service, par usager et par anomalie.
 *
 * <p>Ni numero de piece ni telephone : comme le courriel, le classeur dit ce qui manque, pas la
 * valeur. Largeurs par {@link ExcelLargeurs#ajuster} : {@code autoSizeColumn} echoue en
 * production (aucune police dans l'image).</p>
 */
public final class MembreAnomalieExcelUtils {

    private MembreAnomalieExcelUtils() {
    }

    private static final DateTimeFormatter FMT_JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public static byte[] classeur(Situation s) throws IOException {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle titre = wb.createCellStyle();
            Font grand = wb.createFont();
            grand.setBold(true);
            grand.setFontHeightInPoints((short) 13);
            titre.setFont(grand);
            CellStyle entete = wb.createCellStyle();
            Font gras = wb.createFont();
            gras.setBold(true);
            entete.setFont(gras);
            entete.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            entete.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            entete.setBorderBottom(BorderStyle.THIN);

            String sous = "Personnes physiques créées depuis le " + s.depuis() + ", lues dans la sauvegarde SAF"
                    + (s.dateCopie() == null ? "" : " (données du " + s.dateCopie().replace('T', ' ') + ")")
                    + ". Périmètre : " + s.portee() + ". La correction se fait dans SAF.";
            detail(wb.createSheet("Membres"), titre, entete, s.lignes(),
                    "Membres en anomalie — " + s.lignes().size() + " fiche(s)", sous);
            synthese(wb.createSheet("Par point de service"), titre, entete, "Point de service", s.parPointService(),
                    "Fiches encore en anomalie, par point de service du membre");
            synthese(wb.createSheet("Par usager"), titre, entete, "Usager SAF", s.parUsager(),
                    "Fiches encore en anomalie, par usager qui a créé le membre (compte le plus ancien)");
            synthese(wb.createSheet("Par anomalie"), titre, entete, "Anomalie", s.parAnomalie(),
                    "Une fiche qui cumule deux anomalies compte dans les deux lignes");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void detail(Sheet f, CellStyle titre, CellStyle entete, List<LigneSuivi> lignes,
                               String intitule, String sous) {
        cel(f.createRow(0), 0, intitule, titre);
        cel(f.createRow(1), 0, sous, null);
        String[] noms = {"Point de service", "Libellé", "N° membre", "Nom", "Adhésion", "Anomalies",
                "Anomalies au premier relevé", "Créé par (code)", "Créé par (nom)", "Origine de l'usager",
                "Point de service de l'usager", "Compte", "Signalé le", "État", "Jours", "Corrigé le"};
        Row e = f.createRow(3);
        for (int i = 0; i < noms.length; i++) {
            cel(e, i, noms[i], entete);
        }
        int r = 4;
        for (LigneSuivi l : lignes) {
            Row row = f.createRow(r++);
            int c = 0;
            cel(row, c++, l.codAgence(), null);
            cel(row, c++, l.desAgence(), null);
            cel(row, c++, l.codCliente(), null);
            cel(row, c++, l.nomCliente(), null);
            cel(row, c++, jour(l.dateAdhesion()), null);
            cel(row, c++, String.join(", ", l.anomaliesLibelles()), null);
            cel(row, c++, l.anomaliesInitiales(), null);
            cel(row, c++, l.creePar(), null);
            cel(row, c++, l.nomCreePar(), null);
            cel(row, c++, origine(l.sourceCreateur(), l.creePar()), null);
            cel(row, c++, l.agenceUsager(), null);
            cel(row, c++, l.numCuenta(), null);
            cel(row, c++, jour(l.detecteAt()), null);
            cel(row, c++, etat(l), null);
            row.createCell(c++).setCellValue(l.jours());
            cel(row, c, jour(l.corrigeAt()), null);
        }
        ExcelLargeurs.ajuster(f, noms.length);
    }

    private static void synthese(Sheet f, CellStyle titre, CellStyle entete, String colonne, List<Groupe> groupes,
                                 String sous) {
        cel(f.createRow(0), 0, f.getSheetName(), titre);
        cel(f.createRow(1), 0, sous, null);
        String[] noms = {colonne, "Code", "En anomalie", "dont nouveaux", "Plus ancien (jours)"};
        Row e = f.createRow(3);
        for (int i = 0; i < noms.length; i++) {
            cel(e, i, noms[i], entete);
        }
        int r = 4;
        for (Groupe g : groupes) {
            Row row = f.createRow(r++);
            cel(row, 0, g.libelle(), null);
            cel(row, 1, g.cle(), null);
            row.createCell(2).setCellValue(g.nb());
            row.createCell(3).setCellValue(g.nbNouveaux());
            row.createCell(4).setCellValue(g.plusAncienJours());
        }
        ExcelLargeurs.ajuster(f, noms.length);
    }

    private static String etat(LigneSuivi l) {
        if (l.corrigeAt() == null) {
            return "En anomalie";
        }
        return "CORRIGE".equals(l.fermetureMotif()) ? "Corrigé" : "N'est plus lu dans SAF";
    }

    private static String origine(String source, String creePar) {
        if (creePar == null || creePar.isBlank()) {
            return "inconnu : aucun compte";
        }
        return "PIECE".equals(source) ? "saisie de la pièce (aucun compte)" : "compte le plus ancien";
    }

    private static void cel(Row row, int col, String v, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(v == null ? "" : v);
        if (style != null) {
            c.setCellStyle(style);
        }
    }

    private static String jour(LocalDate d) {
        return d == null ? "" : d.format(FMT_JOUR);
    }

    private static String jour(OffsetDateTime d) {
        return d == null ? "" : d.format(FMT_JOUR);
    }
}
