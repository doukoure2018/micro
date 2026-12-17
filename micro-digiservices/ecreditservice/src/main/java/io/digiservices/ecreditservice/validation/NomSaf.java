package io.digiservices.ecreditservice.validation;

import java.util.Locale;

/**
 * SAF porte le nom et le prenom de l'associe en majuscules. Une correction saisie en minuscules
 * est donc mise en majuscules avant d'etre enregistree dans digi (et, cote ebanking, avant SAF).
 */
public final class NomSaf {

    private NomSaf() {
    }

    /** Majuscules, espaces de bord retires, espaces multiples reduits a un. Null reste null. */
    public static String majuscules(String valeur) {
        if (valeur == null) return null;
        return valeur.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
