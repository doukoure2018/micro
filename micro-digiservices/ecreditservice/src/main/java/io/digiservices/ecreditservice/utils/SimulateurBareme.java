package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Base;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Mode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ce que le simulateur sait d'un type de crédit sans interroger SAF : les frais perçus à
 * l'ouverture, le mode de remboursement quand le catalogue de SAF est faux, et la fiche
 * présentée au public.
 *
 * <p>Relevé dans SAF le 01/01/2027 : barème {@code PR.PR_CARGOS_TIPO_CREDITO} (appliqué tel quel
 * à 91-100 % des crédits ouverts depuis 2025) et catalogue {@code PR.PR_TIPO_CREDITO}. L'Opérationnel
 * a confirmé le même jour que ces frais sont retenus sur le montant du crédit, que le fonds de
 * solidarité n'est pas restitué, et que le prêt social pension (58) est dégressif alors que le
 * catalogue le dit linéaire.</p>
 *
 * <p>La page publique ne lit que cette table : elle doit répondre le soir, quand SAF est en
 * clôture, et n'afficher que des valeurs validées. Si le barème change dans SAF, il se corrige
 * ici, en attendant l'écran de réglage.</p>
 */
public final class SimulateurBareme {

    private static final BigDecimal CENT = new BigDecimal("100");

    public static final String GESTION = "GESTION";
    public static final String SOLIDARITE = "SOLIDARITE";

    private SimulateurBareme() {
    }

    /**
     * Un frais du barème.
     *
     * @param pourcentage vrai : {@code valeur} est un % du montant du crédit ; faux : un montant fixe
     * @param plafond     montant maximal du frais (MON_MAX du barème)
     */
    public record Frais(String categorie, String libelle, boolean pourcentage, BigDecimal valeur, BigDecimal plafond) {
        BigDecimal montant(BigDecimal credit) {
            if (!pourcentage) {
                return valeur.setScale(2, RoundingMode.HALF_UP);
            }
            BigDecimal m = credit.multiply(valeur).divide(CENT, 2, RoundingMode.HALF_UP);
            return plafond != null && m.compareTo(plafond) > 0 ? plafond.setScale(2, RoundingMode.HALF_UP) : m;
        }
    }

    /** La fiche d'un type de crédit. {@code libellePublic} est le nom affiché sur la page publique. */
    public record Fiche(long code, String libellePublic, BigDecimal tauxAnnuel, Base base, Mode mode,
                        int dureeMaxMois, boolean agricole, List<Frais> frais) {
    }

    private static final Map<Long, Fiche> FICHES = new LinkedHashMap<>();

    static {
        // L'ordre est celui de la liste du simulateur du personnel.
        fiche(3, "Crédit commerciale solidaire", "36", Base.FORFAIT_360, Mode.DEGRESSIF, 12, false,
                gestionEtSolidarite("300000000", "180000000", "40000000", "40000000"));
        fiche(33, "Microcrédit kiosque", "18", Base.FORFAIT_360, Mode.LINEAIRE, 12, false, List.of(
                fixe(SOLIDARITE, "Fonds de solidarité caisse", "5000"),
                fixe(SOLIDARITE, "Fonds de solidarité siège", "5000")));
        fiche(2, "Crédit agricole solidaire ordinaire", "36", Base.FORFAIT_360, Mode.DEGRESSIF, 12, true,
                gestionEtSolidarite("24000000", "16000000", "4000000", "4000000"));
        fiche(10, "Crédit agricole solidaire rente", "36", Base.FORFAIT_360, Mode.DEGRESSIF, 12, true,
                gestionEtSolidarite("24000000", "16000000", "4000000", "4000000"));
        fiche(6, "Crédit moyen terme", "30", Base.FORFAIT_360, Mode.DEGRESSIF, 36, false,
                gestionEtSolidarite("100000000", "75000000", "14000000", "14000000"));
        fiche(8, "Crédit dépannage fonctionnaires et retraités", "36", Base.FORFAIT_360, Mode.DEGRESSIF, 12, false, List.of(
                pct(GESTION, "Frais de gestion siège", "2.10", "1000000"),
                pct(GESTION, "Frais de gestion caisse", "0.90", "500000")));
        // 58 : dégressif (décision du 01/01/2027, le catalogue SAF dit linéaire) ; 15 mois car
        // 84 % des crédits réels dépassent les 12 mois du catalogue.
        fiche(58, "Crédit prêt social pension", "18", Base.REEL_365, Mode.DEGRESSIF, 15, false, List.of(
                pct(SOLIDARITE, "Fonds de solidarité caisse", "0.50", "10000000"),
                pct(SOLIDARITE, "Fonds de solidarité siège", "1.00", "20000000")));
        fiche(28, "Crédit avance salaire fonctionnaires virés", "24", Base.FORFAIT_360, Mode.DEGRESSIF, 12, false, List.of(
                pct(GESTION, "Frais de gestion siège", "2.10", "1000000"),
                pct(GESTION, "Frais de gestion caisse", "0.90", "1000000")));
        fiche(5, "Crédit stockage et embouche", "36", Base.FORFAIT_360, Mode.DEGRESSIF, 12, false,
                gestionEtSolidarite("24000000", "16000000", "4000000", "4000000"));
    }

    /** Les types de crédit présentés au public, dans l'ordre d'affichage. */
    public static List<Fiche> fiches() {
        return List.copyOf(FICHES.values());
    }

    public static Fiche fiche(Long code) {
        return code == null ? null : FICHES.get(code);
    }

    /**
     * Le mode de remboursement à appliquer quand il contredit le catalogue de SAF ; null sinon.
     * Aujourd'hui le seul cas est le prêt social pension.
     */
    public static Mode modeImpose(Long code) {
        return code != null && code == 58L ? Mode.DEGRESSIF : null;
    }

    /** Les frais retenus à l'ouverture pour ce type et ce montant ; liste vide si le type n'a pas de barème. */
    public static List<SimulationCreditDto.Frais> fraisPour(Long code, BigDecimal montant) {
        Fiche f = fiche(code);
        List<SimulationCreditDto.Frais> lignes = new ArrayList<>();
        if (f == null || montant == null) {
            return lignes;
        }
        for (Frais fr : f.frais()) {
            lignes.add(SimulationCreditDto.Frais.builder()
                    .categorie(fr.categorie())
                    .libelle(fr.libelle())
                    .tauxPourcent(fr.pourcentage() ? fr.valeur() : null)
                    .montant(fr.montant(montant))
                    .build());
        }
        return lignes;
    }

    /** « 6 % du montant » ou « 10 000 GNF » : le total des frais tel qu'on l'annonce avant tout calcul. */
    public static String fraisEnClair(Fiche f) {
        BigDecimal pourcent = BigDecimal.ZERO;
        BigDecimal fixe = BigDecimal.ZERO;
        for (Frais fr : f.frais()) {
            if (fr.pourcentage()) {
                pourcent = pourcent.add(fr.valeur());
            } else {
                fixe = fixe.add(fr.valeur());
            }
        }
        List<String> parts = new ArrayList<>();
        if (pourcent.signum() > 0) {
            parts.add(pourcent.stripTrailingZeros().toPlainString().replace('.', ',') + " % du montant");
        }
        if (fixe.signum() > 0) {
            DecimalFormatSymbols symboles = new DecimalFormatSymbols(Locale.FRANCE);
            symboles.setGroupingSeparator(' ');
            parts.add(new DecimalFormat("#,##0", symboles).format(fixe) + " GNF");
        }
        return String.join(" + ", parts);
    }

    // ------------------------------------------------------------------ construction

    private static void fiche(long code, String libelle, String taux, Base base, Mode mode, int dureeMaxMois,
                              boolean agricole, List<Frais> frais) {
        FICHES.put(code, new Fiche(code, libelle, new BigDecimal(taux), base, mode, dureeMaxMois, agricole, frais));
    }

    /** Le barème commun : gestion siège 3,5 % + caisse 1,5 %, solidarité caisse 0,5 % + siège 0,5 %. */
    private static List<Frais> gestionEtSolidarite(String plafondSiege, String plafondCaisse,
                                                   String plafondSolCaisse, String plafondSolSiege) {
        return List.of(
                pct(GESTION, "Frais de gestion siège", "3.50", plafondSiege),
                pct(GESTION, "Frais de gestion caisse", "1.50", plafondCaisse),
                pct(SOLIDARITE, "Fonds de solidarité caisse", "0.50", plafondSolCaisse),
                pct(SOLIDARITE, "Fonds de solidarité siège", "0.50", plafondSolSiege));
    }

    private static Frais pct(String categorie, String libelle, String taux, String plafond) {
        return new Frais(categorie, libelle, true, new BigDecimal(taux), new BigDecimal(plafond));
    }

    private static Frais fixe(String categorie, String libelle, String montant) {
        return new Frais(categorie, libelle, false, new BigDecimal(montant), null);
    }
}
