package io.digiservices.ecreditservice.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Le score /100 d'un directeur d'agence sur les corrections (proposition du 11/12/2026), en Java
 * pur pour se tester sans base. Rien ici ne compte un lot : tout se mesure en fiches, rapportees
 * au stock d'anomalies de l'agence vu par SAF.
 *
 * <ul>
 *   <li>assainissement : validees dans SAF / stock de reference (40 points par defaut) ;</li>
 *   <li>couverture : importees / stock de reference (20) ;</li>
 *   <li>delai : moyenne import -> validee, chaque fiche comptant une fois (20 ; plein a 7 j, nul a 30 j) ;</li>
 *   <li>reactivite du DA : validees des 7 jours / (validees des 7 jours + saisies qui attendent
 *       depuis plus de 2 jours) (10) — la date de saisie n'est pas conservee, c'est l'attente
 *       constatee qui est mesuree ;</li>
 *   <li>qualite d'import : refusees a l'import + ecartees « deja conforme » / presentees (10 ;
 *       plein sous 5 %, nul a 30 %).</li>
 * </ul>
 *
 * <p>Sans aucune fiche importee sur la periode, les cinq composantes valent 0 : il n'y a rien a
 * juger. Sans stock de reference (pas de photo SAF) ou sous le seuil, la classe est N.</p>
 */
public final class CorrectionScoreDaCalcul {

    private CorrectionScoreDaCalcul() {
    }

    /** Remplit la ligne avec les pourcentages, les points, le score, la classe et le signal. */
    public static Map<String, Object> calculer(Map<String, Object> l, Map<String, Object> p) {
        long importees = entier(l.get("importees")), validees = entier(l.get("validees"));
        long refusees = entier(l.get("refuseesImport")), dejaConformes = entier(l.get("dejaConformes"));
        long validees7j = entier(l.get("validees7j")), anciennes = entier(l.get("aValiderAnciennes"));
        Long stockRef = l.get("stockReference") == null ? null : entier(l.get("stockReference"));
        Long stockActuel = l.get("stockActuel") == null ? null : entier(l.get("stockActuel"));
        Double delai = l.get("delaiPondere") == null ? null : ((Number) l.get("delaiPondere")).doubleValue();
        Double mediane = l.get("tailleMediane") == null ? null : ((Number) l.get("tailleMediane")).doubleValue();

        double pAss = entier(p.get("scorePoidsAssainissement")), pCouv = entier(p.get("scorePoidsCouverture"));
        double pDelai = entier(p.get("scorePoidsDelai")), pReac = entier(p.get("scorePoidsReactivite"));
        double pQual = entier(p.get("scorePoidsQualite"));
        long delaiPlein = entier(p.get("scoreDelaiPleinJours")), delaiNul = entier(p.get("scoreDelaiNulJours"));
        long qualPleine = entier(p.get("scoreQualitePleinePct")), qualNulle = entier(p.get("scoreQualiteNullePct"));
        long stockMin = entier(p.get("scoreStockMin"));
        long petitsPct = entier(p.get("scorePetitsLotsPct")), petitsReste = entier(p.get("scorePetitsLotsReste"));

        boolean stockConnu = stockRef != null && stockRef > 0;
        Double couverture = stockConnu ? 100.0 * importees / stockRef : null;
        Double assainissement = stockConnu ? 100.0 * validees / stockRef : null;
        double reactivite = validees7j + anciennes == 0 ? 100.0 : 100.0 * validees7j / (validees7j + anciennes);
        long presentees = importees + refusees;
        Double qualite = presentees == 0 ? null : 100.0 * (refusees + dejaConformes) / presentees;

        double ptsAss = 0, ptsCouv = 0, ptsDelai = 0, ptsReac = 0, ptsQual = 0;
        if (importees > 0) {
            ptsAss = stockConnu ? pAss * Math.min(1.0, assainissement / 100.0) : 0;
            ptsCouv = stockConnu ? pCouv * Math.min(1.0, couverture / 100.0) : 0;
            ptsDelai = delai == null ? 0 : pDelai * lineaire(delai, delaiPlein, delaiNul);
            ptsReac = pReac * reactivite / 100.0;
            ptsQual = qualite == null ? 0 : pQual * lineaire(qualite, qualPleine, qualNulle);
        }
        double score = ptsAss + ptsCouv + ptsDelai + ptsReac + ptsQual;

        String classe, motif = null;
        if (!stockConnu) {
            classe = "N";
            motif = "Pas de photo SAF du stock de l'agence";
        } else if (stockRef < stockMin) {
            classe = "N";
            motif = "Stock de reference sous le seuil (" + stockRef + " < " + stockMin + ")";
        } else {
            classe = score >= 80 ? "A" : score >= 60 ? "B" : score >= 40 ? "C" : "D";
        }
        boolean signal = stockConnu && mediane != null && entier(l.get("lots")) > 0
                && mediane < petitsPct * stockRef / 100.0
                && (stockActuel == null ? stockRef : stockActuel) - importees > petitsReste;

        l.put("couverturePct", arrondi(couverture));
        l.put("assainissementPct", arrondi(assainissement));
        l.put("reactivitePct", arrondi(reactivite));
        l.put("qualitePct", arrondi(qualite));
        l.put("delaiPondere", arrondi(delai));
        l.put("tailleMediane", arrondi(mediane));
        l.put("ptsAssainissement", arrondi(ptsAss));
        l.put("ptsCouverture", arrondi(ptsCouv));
        l.put("ptsDelai", arrondi(ptsDelai));
        l.put("ptsReactivite", arrondi(ptsReac));
        l.put("ptsQualite", arrondi(ptsQual));
        l.put("score", "N".equals(classe) ? null : arrondi(score));
        l.put("classe", classe);
        l.put("motifNonNote", motif);
        l.put("signalPetitsLots", signal);
        return l;
    }

    /** 1 en deca de {@code plein}, 0 au-dela de {@code nul}, lineaire entre les deux. */
    static double lineaire(double valeur, double plein, double nul) {
        if (valeur <= plein) {
            return 1.0;
        }
        if (valeur >= nul || nul <= plein) {
            return 0.0;
        }
        return (nul - valeur) / (nul - plein);
    }

    static BigDecimal arrondi(Double v) {
        return v == null ? null : BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP);
    }

    static long entier(Object o) {
        return o == null ? 0 : o instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(o));
    }
}
