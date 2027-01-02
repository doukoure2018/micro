package io.digiservices.clients.portefeuille;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Comparer deux plans de paiement portes en cartes « colonne -> valeur en texte ». La meme regle
 * sert a ecreditservice (le credit a-t-il change depuis la demande ?) et a ebanking (SAF porte-t-il
 * ce que l'appelant a vu ? ce qui est en base apres l'ecriture est-il ce qui etait voulu ?).
 *
 * <p>Un nombre se compare en valeur (1000 = 1000.00), une date a l'instant, un texte sans ses
 * espaces de fin, comme le fait SQL Server. Une valeur absente n'est egale qu'a une valeur absente.</p>
 */
public final class PlanCreditLignes {

    public static final String NUM_CUOTA = "NUM_CUOTA";

    private PlanCreditLignes() {
    }

    public static boolean memeValeur(String a, String b, String type) {
        if (a == null || b == null) {
            return a == null && b == null;
        }
        try {
            if (PlanCreditSafDto.TYPE_NOMBRE.equals(type)) {
                return new BigDecimal(a.trim()).compareTo(new BigDecimal(b.trim())) == 0;
            }
            if (PlanCreditSafDto.TYPE_DATE.equals(type)) {
                return LocalDateTime.parse(a.trim()).equals(LocalDateTime.parse(b.trim()));
            }
        } catch (RuntimeException e) {
            return a.equals(b);
        }
        return a.stripTrailing().equals(b.stripTrailing());
    }

    /** Le nom de la premiere colonne qui differe entre deux lignes ; null si elles sont les memes. */
    public static String premiereDifference(Map<String, String> a, Map<String, String> b,
                                            List<String> colonnes, Map<String, String> types) {
        for (String col : colonnes) {
            if (!memeValeur(a.get(col), b.get(col), types.get(col))) {
                return col;
            }
        }
        return null;
    }

    /**
     * Ce qui differe entre deux plans, en une phrase ; null s'ils sont identiques. Les lignes se
     * rapprochent par leur numero d'echeance, pas par leur rang.
     */
    public static String ecart(List<Map<String, String>> attendu, List<Map<String, String>> trouve,
                               List<String> colonnes, Map<String, String> types) {
        List<Map<String, String>> a = attendu == null ? List.of() : attendu;
        List<Map<String, String>> t = trouve == null ? List.of() : trouve;
        if (a.size() != t.size()) {
            return t.size() + " ligne(s) au plan au lieu de " + a.size();
        }
        Map<BigDecimal, Map<String, String>> parNumero = new HashMap<>();
        for (Map<String, String> l : t) {
            BigDecimal n = numero(l);
            if (n == null || parNumero.put(n, l) != null) {
                return "numéro d'échéance absent ou en double dans le plan";
            }
        }
        for (Map<String, String> l : a) {
            BigDecimal n = numero(l);
            Map<String, String> autre = n == null ? null : parNumero.get(n);
            if (autre == null) {
                return "l'échéance " + (n == null ? "?" : n.toPlainString()) + " est absente du plan";
            }
            String col = premiereDifference(l, autre, colonnes, types);
            if (col != null) {
                return "échéance " + n.toPlainString() + ", colonne " + col + " : " + montre(autre.get(col))
                        + " au lieu de " + montre(l.get(col));
            }
        }
        return null;
    }

    /** NUM_CUOTA d'une ligne, sans ses zeros de fin (0.00 et 0 designent la meme echeance). */
    public static BigDecimal numero(Map<String, String> ligne) {
        String v = ligne == null ? null : ligne.get(NUM_CUOTA);
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(v.trim()).stripTrailingZeros();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static BigDecimal nombre(Map<String, String> ligne, String colonne) {
        String v = ligne == null ? null : ligne.get(colonne);
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** La somme d'une colonne sur les echeances (NUM_CUOTA > 0) ; une valeur absente compte pour zero. */
    public static BigDecimal sommeDesEcheances(List<Map<String, String>> lignes, String colonne) {
        BigDecimal somme = BigDecimal.ZERO;
        for (Map<String, String> l : lignes) {
            BigDecimal n = numero(l);
            BigDecimal v = nombre(l, colonne);
            if (n != null && n.signum() > 0 && v != null) {
                somme = somme.add(v);
            }
        }
        return somme;
    }

    private static String montre(String v) {
        return v == null ? "(vide)" : "« " + v + " »";
    }
}
