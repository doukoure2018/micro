package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.exception.ValidationException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Moteur du simulateur de crédit (lot 1) : crédits à CAPITAL CONSTANT, tels que SAF les calcule.
 *
 * <p>Règles lues sur des plans réels de {@code PR.PR_PLAN_PAGOS} (30/12/2026) :</p>
 * <pre>
 *   capital par échéance = M / N, le reliquat d'arrondi va sur la dernière
 *   type d'échéance 1 (dégressif) : I = K x T/100 x J/B   (K = capital restant dû)
 *       calendrier 2 : J = 30 jours par mois, B = 360
 *       calendrier 1 : J = jours réels entre deux échéances, B = 365 (même en année bissextile)
 *   type d'échéance 7 (linéaire)  : I = M x T/100 x mois/12, quel que soit le calendrier
 *   différé : la première période court de la mise en place à la première échéance,
 *             ses intérêts sont payés avec elle et ne sont jamais ajoutés au capital
 * </pre>
 * La formule d'intérêt est celle d'{@link EcheancierCalculateur#interetProrata} : l'échéancier
 * d'un dossier et la simulation donnent les mêmes chiffres. Les annuités constantes (type 2) et
 * les crédits in fine (types 4 et 5) ne sont pas traités ici.
 */
public final class SimulateurCreditCalculateur {

    private static final int JOURS_PAR_MOIS = 30;
    private static final int DUREE_MAX_MOIS = 120;
    private static final BigDecimal CENT = new BigDecimal("100");

    private SimulateurCreditCalculateur() {
    }

    /** Base de calcul des intérêts : le TIP_CALENDARIO du crédit dans SAF. */
    public enum Base {
        FORFAIT_360("30/360", 360, 2),
        REEL_365("Jours réels / 365", 365, 1);

        public final String libelle;
        public final int baseAnnuelle;
        public final int tipCalendario;

        Base(String libelle, int baseAnnuelle, int tipCalendario) {
            this.libelle = libelle;
            this.baseAnnuelle = baseAnnuelle;
            this.tipCalendario = tipCalendario;
        }

        public static Base de(String code, Base defaut) {
            if (code == null || code.isBlank()) {
                return defaut;
            }
            try {
                return valueOf(code.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("Base de calcul inconnue : " + code);
            }
        }
    }

    /** Mode d'intérêt : le TIP_CUOTA du crédit dans SAF, pour les deux types à capital constant. */
    public enum Mode {
        DEGRESSIF("Dégressif (sur le capital restant dû)", "1"),
        LINEAIRE("Linéaire (sur le montant initial)", "7");

        public final String libelle;
        public final String tipCuota;

        Mode(String libelle, String tipCuota) {
            this.libelle = libelle;
            this.tipCuota = tipCuota;
        }

        public static Mode de(String code, Mode defaut) {
            if (code == null || code.isBlank()) {
                return defaut;
            }
            try {
                return valueOf(code.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("Mode d'intérêt inconnu : " + code);
            }
        }
    }

    /** Les six périodicités en mois de SAF (PER_CUOTA). Celles en jours ne servent pas. */
    public enum Periodicite {
        ME("Mensuelle", 1),
        BI("Bimestrielle", 2),
        TR("Trimestrielle", 3),
        CU("Quadrimestrielle", 4),
        SE("Semestrielle", 6),
        AN("Annuelle", 12);

        public final String libelle;
        public final int mois;

        Periodicite(String libelle, int mois) {
            this.libelle = libelle;
            this.mois = mois;
        }

        public static Periodicite de(String code) {
            if (code == null || code.isBlank()) {
                return ME;
            }
            try {
                return valueOf(code.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("Périodicité inconnue : " + code);
            }
        }
    }

    /**
     * @param montant          M ; ignoré par {@link #montantMaximal}
     * @param tauxAnnuelPct    T, en % l'an
     * @param dureeMois        durée totale, différé compris
     * @param differeMois      mois sans remboursement avant la première période
     * @param premiereEcheance date saisie à la main ; null = calculée
     * @param agricole         crédits CAS / CAS-R : règle de dates du 18/09/2026
     */
    public record Parametres(BigDecimal montant, BigDecimal tauxAnnuelPct, int dureeMois, int differeMois,
                             Periodicite periodicite, LocalDate miseEnPlace, LocalDate premiereEcheance,
                             Base base, Mode mode, boolean agricole) {
    }

    /** Les dates et les jours d'intérêts de chaque période : tout ce qui ne dépend pas du montant. */
    private record Calendrier(int nombreEcheances, List<LocalDate> dates, long[] jours, boolean regleAgricole) {
    }

    // =====================================================================================

    public static SimulationCreditDto calculer(Parametres p) {
        if (p.montant() == null || p.montant().signum() <= 0) {
            throw new ValidationException("Le montant du crédit doit être supérieur à 0");
        }
        Calendrier cal = calendrier(p);
        int n = cal.nombreEcheances();
        BigDecimal montant = p.montant().setScale(2, RoundingMode.HALF_UP);
        BigDecimal capitalParEcheance = montant.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
        BigDecimal capitalRestant = montant;
        BigDecimal totalInterets = BigDecimal.ZERO;
        BigDecimal echeanceMax = BigDecimal.ZERO;
        int numeroMax = 1;
        List<SimulationCreditDto.Ligne> lignes = new ArrayList<>(n);

        for (int k = 1; k <= n; k++) {
            long jours = cal.jours()[k - 1];
            // Linéaire : l'intérêt porte sur le montant initial, en mois forfaitaires
            BigDecimal assiette = p.mode() == Mode.LINEAIRE ? montant : capitalRestant;
            int baseAnnuelle = p.mode() == Mode.LINEAIRE ? Base.FORFAIT_360.baseAnnuelle : p.base().baseAnnuelle;
            BigDecimal interet = EcheancierCalculateur.interetProrata(assiette, p.tauxAnnuelPct(), jours, baseAnnuelle);
            // La dernière échéance solde le capital (absorbe le reliquat d'arrondi)
            BigDecimal capital = (k == n) ? capitalRestant : capitalParEcheance;
            BigDecimal echeance = capital.add(interet);
            BigDecimal apres = capitalRestant.subtract(capital);

            lignes.add(SimulationCreditDto.Ligne.builder()
                    .numero(k)
                    .dateEcheance(cal.dates().get(k - 1))
                    .jours(jours)
                    .capitalRestantAvant(capitalRestant)
                    .capital(capital)
                    .interet(interet)
                    .montant(echeance)
                    .capitalRestantApres(apres)
                    .build());

            totalInterets = totalInterets.add(interet);
            if (echeance.compareTo(echeanceMax) > 0) {
                echeanceMax = echeance;
                numeroMax = k;
            }
            capitalRestant = apres;
        }

        LocalDate premiere = cal.dates().get(0);
        LocalDate derniere = cal.dates().get(n - 1);
        Base baseAffichee = p.mode() == Mode.LINEAIRE ? Base.FORFAIT_360 : p.base();
        long plazo = baseAffichee == Base.REEL_365
                ? ChronoUnit.DAYS.between(p.miseEnPlace(), derniere)
                : (long) p.dureeMois() * JOURS_PAR_MOIS;

        return SimulationCreditDto.builder()
                .montant(montant)
                .tauxAnnuel(p.tauxAnnuelPct())
                .tauxMensuel(p.tauxAnnuelPct().divide(BigDecimal.valueOf(12), 4, RoundingMode.HALF_UP).stripTrailingZeros())
                .dureeMois(p.dureeMois())
                .differeMois(p.differeMois())
                .periodicite(p.periodicite().name())
                .periodiciteLibelle(p.periodicite().libelle)
                .moisParPeriode(p.periodicite().mois)
                .nombreEcheances(n)
                .miseEnPlace(p.miseEnPlace())
                .base(baseAffichee.name())
                .baseLibelle(baseAffichee.libelle)
                .mode(p.mode().name())
                .modeLibelle(p.mode().libelle)
                .premiereEcheanceSaisie(p.premiereEcheance() != null)
                .regleAgricole(cal.regleAgricole())
                .lignes(lignes)
                .totalCapital(montant)
                .totalInterets(totalInterets.setScale(2, RoundingMode.HALF_UP))
                .totalARembourser(montant.add(totalInterets).setScale(2, RoundingMode.HALF_UP))
                .echeanceMax(echeanceMax)
                .numeroEcheanceMax(numeroMax)
                .coutPourcent(totalInterets.multiply(CENT).divide(montant, 2, RoundingMode.HALF_UP))
                .datePremiereEcheance(premiere)
                .dateDerniereEcheance(derniere)
                .reperesSaf(SimulationCreditDto.ReperesSaf.builder()
                        .plazoCreditoJours(plazo)
                        .cantCuotas(n)
                        .perCuota(p.periodicite().name())
                        .tasaInteresAnnuelle(p.tauxAnnuelPct())
                        .tipCalendario(baseAffichee.tipCalendario)
                        .tipCuota(p.mode().tipCuota)
                        .fecInicioPlan(premiere)
                        .build())
                .alertes(List.of())
                .build();
    }

    /**
     * Calcul inverse : le montant le plus élevé dont AUCUNE échéance ne dépasse ce que le membre
     * peut payer. L'échéance la plus lourde est en général la première, mais pas toujours en
     * jours réels (une période de 31 jours après une de 28) : on prend donc le maximum sur
     * toutes les échéances, puis on arrondit le montant au palier inférieur.
     *
     * @param palier arrondi du montant proposé (1 000 = au millier de francs inférieur)
     */
    public static BigDecimal montantMaximal(Parametres p, BigDecimal echeanceSupportable, BigDecimal palier) {
        if (echeanceSupportable == null || echeanceSupportable.signum() <= 0) {
            throw new ValidationException("Indiquez ce que le membre peut payer par échéance");
        }
        Calendrier cal = calendrier(p);
        int n = cal.nombreEcheances();
        // Poids d'une échéance pour 1 franc emprunté : 1/N + part d'assiette x T x J / (100 x B)
        double poidsMax = 0;
        double taux = p.tauxAnnuelPct().doubleValue() / 100d;
        for (int k = 1; k <= n; k++) {
            double assiette = p.mode() == Mode.LINEAIRE ? 1d : 1d - (k - 1) / (double) n;
            int baseAnnuelle = p.mode() == Mode.LINEAIRE ? Base.FORFAIT_360.baseAnnuelle : p.base().baseAnnuelle;
            double poids = 1d / n + assiette * taux * cal.jours()[k - 1] / baseAnnuelle;
            poidsMax = Math.max(poidsMax, poids);
        }
        BigDecimal pas = (palier == null || palier.signum() <= 0) ? BigDecimal.ONE : palier;
        BigDecimal montant = BigDecimal.valueOf(echeanceSupportable.doubleValue() / poidsMax)
                .divide(pas, 0, RoundingMode.DOWN).multiply(pas);
        // Les arrondis au centime peuvent faire dépasser d'un rien : on redescend d'un palier
        for (int essai = 0; essai < 5 && montant.signum() > 0; essai++) {
            Parametres candidat = new Parametres(montant, p.tauxAnnuelPct(), p.dureeMois(), p.differeMois(),
                    p.periodicite(), p.miseEnPlace(), p.premiereEcheance(), p.base(), p.mode(), p.agricole());
            if (calculer(candidat).getEcheanceMax().compareTo(echeanceSupportable) <= 0) {
                return montant;
            }
            montant = montant.subtract(pas);
        }
        if (montant.signum() <= 0) {
            throw new ValidationException("L'échéance indiquée est trop faible pour ces modalités");
        }
        return montant;
    }

    // =====================================================================================

    private static Calendrier calendrier(Parametres p) {
        if (p.tauxAnnuelPct() == null || p.tauxAnnuelPct().signum() < 0) {
            throw new ValidationException("Le taux d'intérêt ne peut pas être négatif");
        }
        if (p.dureeMois() < 1 || p.dureeMois() > DUREE_MAX_MOIS) {
            throw new ValidationException("La durée du crédit doit être comprise entre 1 et " + DUREE_MAX_MOIS + " mois");
        }
        if (p.differeMois() < 0) {
            throw new ValidationException("Le différé (en mois) ne peut pas être négatif");
        }
        if (p.differeMois() >= p.dureeMois()) {
            throw new ValidationException("Le différé doit être inférieur à la durée totale du crédit");
        }
        if (p.miseEnPlace() == null) {
            throw new ValidationException("La date de mise en place est obligatoire");
        }
        int pas = p.periodicite().mois;
        int moisRemboursement = p.dureeMois() - p.differeMois();
        if (moisRemboursement % pas != 0) {
            throw new ValidationException(String.format(
                    "Modalités incohérentes : la durée (%d mois) moins le différé (%d mois) laisse %d mois, "
                            + "ce qui n'est pas un multiple de la périodicité %s (%d mois)",
                    p.dureeMois(), p.differeMois(), moisRemboursement,
                    p.periodicite().libelle.toLowerCase(), pas));
        }
        int n = moisRemboursement / pas;

        // Règle agricole du 18/09/2026 (CAS, CAS-R, mensuel, avec moratoire) : la première
        // échéance tombe à l'octroi + G mois et porte G + 1 mois d'intérêts. Elle ne joue que si
        // l'utilisateur n'a pas saisi lui-même la date, et qu'on calcule en 30/360.
        boolean forfait = p.mode() == Mode.LINEAIRE || p.base() == Base.FORFAIT_360;
        boolean regleAgricole = p.agricole() && pas == 1 && p.differeMois() >= 1
                && p.premiereEcheance() == null && forfait;

        LocalDate premiere;
        if (p.premiereEcheance() != null) {
            if (!p.premiereEcheance().isAfter(p.miseEnPlace())) {
                throw new ValidationException("La première échéance doit être postérieure à la mise en place");
            }
            premiere = p.premiereEcheance();
        } else if (regleAgricole) {
            premiere = p.miseEnPlace().plusMonths(p.differeMois());
        } else {
            premiere = p.miseEnPlace().plusMonths((long) p.differeMois() + pas);
        }

        List<LocalDate> dates = new ArrayList<>(n);
        long[] jours = new long[n];
        LocalDate precedente = p.miseEnPlace();
        for (int k = 1; k <= n; k++) {
            // Toujours depuis la première échéance : un 31 ne dérive pas vers le 28 après février
            LocalDate date = premiere.plusMonths((long) (k - 1) * pas);
            dates.add(date);
            if (forfait) {
                if (k > 1) {
                    jours[k - 1] = (long) pas * JOURS_PAR_MOIS;
                } else if (p.premiereEcheance() != null) {
                    jours[0] = jours30360(p.miseEnPlace(), premiere);
                } else {
                    jours[0] = (long) (p.differeMois() + pas) * JOURS_PAR_MOIS;
                }
            } else {
                jours[k - 1] = ChronoUnit.DAYS.between(precedente, date);
            }
            precedente = date;
        }
        if (jours[0] <= 0) {
            throw new ValidationException("La première échéance doit être postérieure à la mise en place");
        }
        return new Calendrier(n, dates, jours, regleAgricole);
    }

    /** Nombre de jours en convention 30/360 (relevé sur SAF : 28/08/2026 -> 20/03/2027 = 202 jours). */
    static long jours30360(LocalDate debut, LocalDate fin) {
        int j1 = Math.min(debut.getDayOfMonth(), 30);
        int j2 = Math.min(fin.getDayOfMonth(), 30);
        return (fin.getYear() - debut.getYear()) * 360L
                + (fin.getMonthValue() - debut.getMonthValue()) * 30L
                + (j2 - j1);
    }
}
