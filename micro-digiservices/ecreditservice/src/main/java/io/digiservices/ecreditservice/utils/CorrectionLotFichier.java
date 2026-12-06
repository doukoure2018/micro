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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * Lecture du fichier Excel des personnes physiques a corriger (V230).
 *
 * <p>La lecture ne suppose qu'une chose : une colonne porte le numero de membre. Elle est
 * reconnue par son en-tete (« code client », « membre »…) ou, faute d'en-tete, parce qu'elle
 * contient des numeros a onze chiffres. Un nom et une observation sont repris si une colonne
 * les annonce.</p>
 *
 * <p>Le format de reference est l'export de la BI (03/12/2026) : NBRE CLIENTS, POINTS DE
 * SERVICE, DATE ADHESION, CODE CLIENT, NOM CLIENT, DATE NAISSANCE, TEL 1-3, PIECE IDENTITE,
 * NUMERO PIECE IDENTITE, DATE EXPIRATION PI, PROFESSION, SECTEUR ACTIVITE, SOUS SECTEUR
 * ACTIVITE. Il ne nomme pas l'anomalie : c'est la cellule vide qui la dit. Quand le fichier
 * porte ces colonnes, chaque ligne rend donc la liste de ses champs vides.</p>
 */
public final class CorrectionLotFichier {

    /** Une ligne du fichier, telle que lue : rien n'est encore juge. */
    public record Ligne(int numero, String membre, String nom, String observation, List<String> anomalies) {
        public Ligne(int numero, String membre, String nom, String observation) {
            this(numero, membre, nom, observation, null);
        }
    }

    /** Les champs dont une cellule vide est une anomalie, dans l'ordre ou on les annonce. */
    public static final Map<String, String> LIBELLES_ANOMALIES = new LinkedHashMap<>();
    static {
        LIBELLES_ANOMALIES.put("NAISSANCE", "date de naissance");
        LIBELLES_ANOMALIES.put("TELEPHONE", "téléphone");
        LIBELLES_ANOMALIES.put("PIECE", "type de pièce d'identité");
        LIBELLES_ANOMALIES.put("NUMERO_PIECE", "numéro de la pièce d'identité");
        LIBELLES_ANOMALIES.put("EXPIRATION", "date d'expiration de la pièce d'identité");
        LIBELLES_ANOMALIES.put("PROFESSION", "profession");
        LIBELLES_ANOMALIES.put("SECTEUR", "secteur d'activité");
        // Anomalies que seul le controle SAF sait voir (une cellule pleine mais fausse).
        LIBELLES_ANOMALIES.put("AGE", "date de naissance invraisemblable");
        LIBELLES_ANOMALIES.put("NOM", "nom");
        LIBELLES_ANOMALIES.put("NOM_CHIFFRES", "chiffres dans le nom");
    }

    /** « date d'expiration de la pièce d'identité, secteur d'activité » ; nul s'il n'y a rien a dire. */
    public static String libelles(Collection<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return null;
        }
        List<String> noms = new ArrayList<>();
        for (String code : LIBELLES_ANOMALIES.keySet()) {
            if (codes.contains(code)) {
                noms.add(LIBELLES_ANOMALIES.get(code));
            }
        }
        return noms.isEmpty() ? null : String.join(", ", noms);
    }

    /** Le code d'anomalie qu'annonce un en-tete (deja simplifie), ou nul. */
    static String anomalieDeLEntete(String t) {
        if (t.contains("naissance")) return "NAISSANCE";
        if (t.equals("tel1") || t.equals("telephone") || t.equals("telephone1") || t.equals("telprincipal")) return "TELEPHONE";
        if (t.contains("expiration")) return "EXPIRATION";
        if (t.startsWith("numeropiece") || t.startsWith("numpiece") || t.equals("numpi") || t.equals("numeropi")) return "NUMERO_PIECE";
        if (t.equals("pieceidentite") || t.equals("typepiece") || t.equals("typepieceidentite")) return "PIECE";
        if (t.equals("profession")) return "PROFESSION";
        if (t.contains("secteur")) return "SECTEUR";
        return null;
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
            Map<Integer, String> colAnomalies = new LinkedHashMap<>();
            for (int r = feuille.getFirstRowNum(); r <= Math.min(feuille.getLastRowNum(), feuille.getFirstRowNum() + LIGNES_D_ENTETE_MAX); r++) {
                Row ligne = feuille.getRow(r);
                if (ligne == null) {
                    continue;
                }
                // « CODE CLIENT » l'emporte sur « NBRE CLIENTS » ou « NOM CLIENT », qui parlent aussi de client.
                for (boolean franc : new boolean[]{true, false}) {
                    for (Cell c : ligne) {
                        String t = simplifier(texte(c, format));
                        if (colMembre < 0 && (franc ? estEnteteMembre(t) : estEnteteMembreProbable(t))) {
                            colMembre = c.getColumnIndex();
                            ligneEntete = r;
                        }
                    }
                }
                if (ligneEntete == r) {
                    for (Cell c : ligne) {
                        String t = simplifier(texte(c, format));
                        if (c.getColumnIndex() == colMembre) {
                            continue;
                        }
                        String anomalie = anomalieDeLEntete(t);
                        if (anomalie != null) {
                            colAnomalies.put(c.getColumnIndex(), anomalie);
                        } else if (colObservation < 0 && (t.contains("observ") || t.contains("anomal") || t.contains("corriger")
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
                List<String> anomalies = null;
                if (!colAnomalies.isEmpty()) {
                    anomalies = new ArrayList<>();
                    for (Map.Entry<Integer, String> a : colAnomalies.entrySet()) {
                        if (texte(ligne.getCell(a.getKey()), format).isBlank() && !anomalies.contains(a.getValue())) {
                            anomalies.add(a.getValue());
                        }
                    }
                }
                lignes.add(new Ligne(r + 1, membre.trim(),
                        colNom < 0 ? null : vide(texte(ligne.getCell(colNom), format)),
                        colObservation < 0 ? null : vide(texte(ligne.getCell(colObservation), format)), anomalies));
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
        return t.contains("membre") || t.equals("code") || t.contains("codcliente") || t.contains("codeclient")
                || t.contains("codclient") || t.contains("numeroclient") || t.contains("numclient")
                || t.contains("matricule");
    }

    /** Faute d'en-tete franc : une colonne qui parle de client sans etre un nom ni un nombre. */
    private static boolean estEnteteMembreProbable(String t) {
        return t.contains("client") && !t.startsWith("nom") && !t.startsWith("nbre") && !t.startsWith("nombre")
                && !t.startsWith("nb") && !t.startsWith("prenom");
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
