package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.MembreAnomalieDto;

import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ce qui fait qu'une personne physique est « en anomalie » (alerte du 03/12/2026). Les regles
 * reprennent les controles de la page BI « Adhesions en anomalie – Personnes physiques » et
 * vivent ici, en Java pur, pour se tester sans base et se regler sans toucher a la requete SAF.
 *
 * <p>Etalonnage du 03/12/2026 sur l'export BI de l'agence de KALOUM (755 membres) : ces regles
 * retrouvent les 755, et en ajoutent 10 que la BI ne montre pas — 5 dates de naissance
 * posterieures a l'adhesion, 1 membre sans aucune piece, 4 noms contenant un chiffre. Les deux
 * premiers cas sont des defauts certains et restent signales. Le troisieme n'est pas un controle
 * confirme de la BI : {@link #NOM_CHIFFRES} existe mais n'est pas actif par defaut.</p>
 *
 * <p>La borne d'age vient du meme export : la BI signale 93,5 ans et 111 ans, pas 92,4 ans.</p>
 */
public final class MembreAnomalieVerdict {

    public static final String NAISSANCE = "NAISSANCE";
    public static final String AGE = "AGE";
    public static final String TELEPHONE = "TELEPHONE";
    public static final String PIECE = "PIECE";
    public static final String NUMERO_PIECE = "NUMERO_PIECE";
    public static final String EXPIRATION = "EXPIRATION";
    public static final String PROFESSION = "PROFESSION";
    public static final String SECTEUR = "SECTEUR";
    public static final String NOM = "NOM";
    public static final String NOM_CHIFFRES = "NOM_CHIFFRES";

    /** Activite « A NE PAS UTILISER » : c'est elle qui laisse le secteur vide dans la BI. */
    static final String ACTIVITE_INTERDITE = "199";

    /** Tous les criteres confirmes ; {@code NOM_CHIFFRES} s'ajoute par reglage. */
    public static final String CRITERES_PAR_DEFAUT =
            "NAISSANCE,AGE,TELEPHONE,PIECE,NUMERO_PIECE,EXPIRATION,PROFESSION,SECTEUR,NOM";

    private static final Map<String, String> LIBELLES = new LinkedHashMap<>();
    static {
        LIBELLES.put(NAISSANCE, "date de naissance absente");
        LIBELLES.put(AGE, "date de naissance invraisemblable");
        LIBELLES.put(TELEPHONE, "téléphone (9 chiffres attendus)");
        LIBELLES.put(PIECE, "aucune pièce d'identité");
        LIBELLES.put(NUMERO_PIECE, "numéro de la pièce d'identité");
        LIBELLES.put(EXPIRATION, "date d'expiration de la pièce d'identité");
        LIBELLES.put(PROFESSION, "profession");
        LIBELLES.put(SECTEUR, "secteur d'activité");
        LIBELLES.put(NOM, "nom absent");
        LIBELLES.put(NOM_CHIFFRES, "chiffres dans le nom");
    }

    /** L'usager a qui la creation du membre est imputee, et d'ou on le tient. */
    public record Createur(String code, String nom, String source) {
    }

    private MembreAnomalieVerdict() {
    }

    /**
     * Les codes des defauts du membre, dans l'ordre des colonnes de la BI ; liste vide = fiche
     * conforme. Seuls les criteres {@code actifs} sont rendus.
     */
    public static List<String> anomalies(MembreAnomalieDto m, Set<String> actifs, int ageMax) {
        List<String> a = new ArrayList<>();
        LocalDate naissance = m.getDateNaissance();
        if (naissance == null) {
            a.add(NAISSANCE);
        } else {
            // L'age se juge au jour de l'adhesion : un membre ne vieillit pas dans l'alerte.
            LocalDate repere = m.getDateAdhesion() == null ? LocalDate.now() : m.getDateAdhesion();
            if (naissance.isAfter(repere) || Period.between(naissance, repere).getYears() >= ageMax) {
                a.add(AGE);
            }
        }
        String tel = vide(m.getTelPrincipal()) ? "" : m.getTelPrincipal().replace(" ", "");
        if (!tel.matches("\\d{9}")) {
            a.add(TELEPHONE);
        }
        if (m.getNbPieces() <= 0) {
            a.add(PIECE);
        } else {
            if (m.getNbSansNumero() > 0) {
                a.add(NUMERO_PIECE);
            }
            if (m.getNbSansDate() > 0) {
                a.add(EXPIRATION);
            }
        }
        if (vide(m.getCodProfesion())) {
            a.add(PROFESSION);
        }
        if (vide(m.getCodActividad()) || ACTIVITE_INTERDITE.equals(m.getCodActividad().trim())) {
            a.add(SECTEUR);
        }
        if (vide(m.getNomCliente())) {
            a.add(NOM);
        } else if (m.getNomCliente().chars().anyMatch(Character::isDigit)) {
            a.add(NOM_CHIFFRES);
        }
        a.removeIf(code -> !actifs.contains(code));
        return a;
    }

    /**
     * Le createur : l'usager du compte le plus ancien (la requete SAF a deja choisi ce compte).
     * Un membre sans compte n'a pas d'usager par cette voie — 309 cas sur 7 508 en 2026 — et on
     * retient alors celui qui a saisi sa piece d'identite, en le disant.
     */
    public static Createur createur(MembreAnomalieDto m) {
        if (!vide(m.getCreePar())) {
            return new Createur(m.getCreePar().trim(), m.getNomCreePar(), "COMPTE");
        }
        if (!vide(m.getPieceCreeePar())) {
            return new Createur(m.getPieceCreeePar().trim(), m.getNomPieceCreeePar(), "PIECE");
        }
        return new Createur(null, null, null);
    }

    /** « date d'expiration de la pièce d'identité, secteur d'activité » a partir de « EXPIRATION,SECTEUR ». */
    public static String libelles(String codes) {
        if (vide(codes)) {
            return "";
        }
        List<String> l = new ArrayList<>();
        for (String c : codes.split(",")) {
            String code = c.trim();
            if (!code.isEmpty()) {
                l.add(LIBELLES.getOrDefault(code, code));
            }
        }
        return String.join(", ", l);
    }

    public static String libelle(String code) {
        return LIBELLES.getOrDefault(code, code);
    }

    private static boolean vide(String v) {
        return v == null || v.isBlank();
    }
}
