package io.digiservices.ecreditservice.utils;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.InputStream;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lecture du fichier Excel des personnes physiques a corriger (V230).
 *
 * <p>Le format definitif n'est pas encore fourni (02/12/2026). La lecture ne suppose donc
 * qu'une chose : une colonne porte le numero de membre. Elle est reconnue par son en-tete
 * (« membre », « client », « code ») ou, faute d'en-tete, parce qu'elle contient des numeros
 * a onze chiffres. Un nom et une observation sont repris si une colonne les annonce.</p>
 */
public final class CorrectionLotFichier {

    /** Une ligne du fichier, telle que lue : rien n'est encore juge. */
    public record Ligne(int numero, String membre, String nom, String observation) {
    }

    private static final int LIGNES_D_ENTETE_MAX = 10;
    public static final int LIGNES_MAX = 20_000;

    private CorrectionLotFichier() {
    }

    public static List<Ligne> lire(InputStream flux) {
        try (Workbook classeur = WorkbookFactory.create(flux)) {
            Sheet feuille = classeur.getNumberOfSheets() == 0 ? null : classeur.getSheetAt(0);
            if (feuille == null) {
                throw new IllegalArgumentException("Le fichier ne contient aucune feuille");
            }
            DataFormatter format = new DataFormatter(Locale.FRANCE);
            int ligneEntete = -1, colMembre = -1, colNom = -1, colObservation = -1;
            for (int r = feuille.getFirstRowNum(); r <= Math.min(feuille.getLastRowNum(), feuille.getFirstRowNum() + LIGNES_D_ENTETE_MAX); r++) {
                Row ligne = feuille.getRow(r);
                if (ligne == null) {
                    continue;
                }
                for (Cell c : ligne) {
                    String t = simplifier(texte(c, format));
                    if (colMembre < 0 && estEnteteMembre(t)) {
                        colMembre = c.getColumnIndex();
                        ligneEntete = r;
                    }
                }
                if (ligneEntete == r) {
                    for (Cell c : ligne) {
                        String t = simplifier(texte(c, format));
                        if (c.getColumnIndex() == colMembre) {
                            continue;
                        }
                        if (colObservation < 0 && (t.contains("observ") || t.contains("anomal") || t.contains("corriger")
                                || t.contains("erreur") || t.contains("remarque") || t.contains("motif"))) {
                            colObservation = c.getColumnIndex();
                        } else if (colNom < 0 && (t.startsWith("nom") || t.contains("prenom"))) {
                            colNom = c.getColumnIndex();
                        }
                    }
                    break;
                }
            }
            if (colMembre < 0) {
                colMembre = colonneDesNumeros(feuille, format);
            }
            if (colMembre < 0) {
                throw new IllegalArgumentException("Aucune colonne de numéros de membre n'a été trouvée : "
                        + "nommez la colonne « Numéro de membre » ou placez-y des numéros à 11 chiffres");
            }
            List<Ligne> lignes = new ArrayList<>();
            for (int r = ligneEntete + 1; r <= feuille.getLastRowNum(); r++) {
                Row ligne = feuille.getRow(r);
                if (ligne == null) {
                    continue;
                }
                String membre = texte(ligne.getCell(colMembre), format);
                if (membre.isBlank()) {
                    continue;
                }
                lignes.add(new Ligne(r + 1, membre.trim(),
                        colNom < 0 ? null : vide(texte(ligne.getCell(colNom), format)),
                        colObservation < 0 ? null : vide(texte(ligne.getCell(colObservation), format))));
                if (lignes.size() > LIGNES_MAX) {
                    throw new IllegalArgumentException("Le fichier dépasse " + LIGNES_MAX + " lignes");
                }
            }
            return lignes;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Fichier illisible : déposez un classeur Excel (.xlsx ou .xls)");
        }
    }

    private static boolean estEnteteMembre(String t) {
        return t.contains("membre") || t.contains("client") || t.equals("code") || t.contains("codcliente")
                || t.contains("matricule");
    }

    /** Sans en-tete : la premiere colonne dont une cellule des premieres lignes est un numero a 11 chiffres. */
    private static int colonneDesNumeros(Sheet feuille, DataFormatter format) {
        for (int r = feuille.getFirstRowNum(); r <= Math.min(feuille.getLastRowNum(), feuille.getFirstRowNum() + LIGNES_D_ENTETE_MAX); r++) {
            Row ligne = feuille.getRow(r);
            if (ligne == null) {
                continue;
            }
            for (Cell c : ligne) {
                if (normaliser(texte(c, format)).matches("\\d{11}")) {
                    return c.getColumnIndex();
                }
            }
        }
        return -1;
    }

    /** Un numero saisi comme nombre arrive en notation scientifique : on le remet en chiffres. */
    static String texte(Cell c, DataFormatter format) {
        if (c == null) {
            return "";
        }
        if (c.getCellType() == CellType.NUMERIC) {
            return BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        return format.formatCellValue(c);
    }

    /** Enleve espaces, points, tirets et apostrophes : un numero copie d'un tableur arrive souvent avec. */
    public static String normaliser(String numero) {
        return numero == null ? "" : numero.replaceAll("[\\s.\\-'’  ]", "").trim();
    }

    private static String simplifier(String t) {
        return Normalizer.normalize(t == null ? "" : t, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String vide(String t) {
        return t == null || t.isBlank() ? null : t.trim();
    }
}
