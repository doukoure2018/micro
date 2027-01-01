package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.exception.ValidationException;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Moteur du simulateur de crédit : les cinq types d'échéance de SAF, tels que SAF les calcule.
 *
 * <p>Règles lues sur des plans réels de {@code PR.PR_PLAN_PAGOS} (30/12/2026) :</p>
 * <pre>
 *   intérêt d'une période : I = K x T/100 x J/B   (K = capital restant dû)
 *       calendrier 2 : J = 30 jours par mois, B = 360
 *       calendrier 1 : J = jours réels entre deux échéances, B = 365 (même en année bissextile)
 *   type 1 (dégressif) : capital = M / N, le reliquat d'arrondi va sur la dernière échéance
 *   type 7 (linéaire)  : capital = M / N ; I = M x T/100 x mois/12, quel que soit le calendrier
 *   type 2 (échéance constante) : A tel que le capital soit soldé à la dernière échéance,
 *       résolu sur les jours réels du calendrier du crédit (en 30/360 : l'annuité classique)
 *   type 5 : intérêts payés à chaque échéance, capital remboursé en une fois à la dernière
 *   type 4 : une seule échéance à terme, capital et intérêts de toute la durée ensemble
 *   différé : la première période court de la mise en place à la première échéance,
 *             ses intérêts sont payés avec elle et ne sont jamais ajoutés au capital
 * </pre>
 * La formule d'intérêt est celle d'{@link EcheancierCalculateur#interetProrata} : l'échéancier
 * d'un dossier et la simulation donnent les mêmes chiffres. Le type 3 (7 crédits atypiques)
 * n'est pas traité. Une seule règle n'a pas de plan réel pour la confirmer : l'échéance
 * constante AVEC différé, où les intérêts du différé s'ajoutent à la première échéance.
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

    /** Mode de remboursement : le TIP_CUOTA (type d'échéance) du crédit dans SAF. */
    public enum Mode {
        DEGRESSIF("Dégressif (sur le capital restant dû)", "1"),
        LINEAIRE("Linéaire (sur le montant initial)", "7"),
        ANNUITE("Échéance constante", "2"),
        INTERETS_PERIODIQUES("Intérêts à chaque échéance, capital à la fin", "5"),
        IN_FINE("Une seule échéance à terme", "4");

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
                throw new ValidationException("Mode de remboursement inconnu : " + code);
            }
        }

        /** Le mode correspondant à un TIP_CUOTA de SAF ; le type 3, atypique, retombe sur le dégressif. */
        public static Mode deTipCuota(String tipCuota) {
            String code = tipCuota == null ? "" : tipCuota.trim();
            for (Mode m : values()) {
                if (m.tipCuota.equals(code)) {
                    return m;
                }
            }
            return DEGRESSIF;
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

    /**
     * Les dates et les jours d'intérêts de chaque période : tout ce qui ne dépend pas du montant.
     *
     * @param joursDiffere part de la première période qui précède une période ordinaire (0 sans différé)
     */
    private record Calendrier(int nombreEcheances, List<LocalDate> dates, long[] jours, boolean regleAgricole,
                              long joursDiffere) {
    }

    // =====================================================================================

    public static SimulationCreditDto calculer(Parametres p) {
        if (p.montant() == null || p.montant().signum() <= 0) {
            throw new ValidationException("Le montant du crédit doit être supérieur à 0");
        }
        Calendrier cal = calendrier(p);
        int n = cal.nombreEcheances();
        BigDecimal montant = p.montant().setScale(2, RoundingMode.HALF_UP);
        int baseAnnuelle = baseAnnuelle(p);
        List<SimulationCreditDto.Ligne> lignes = echeances(montant, p.tauxAnnuelPct(), p.mode(), baseAnnuelle, periodes(cal));
        BigDecimal totalInterets = BigDecimal.ZERO;
        BigDecimal echeanceMax = BigDecimal.ZERO;
        int numeroMax = 1;
        for (SimulationCreditDto.Ligne l : lignes) {
            totalInterets = totalInterets.add(l.getInteret());
            if (l.getMontant().compareTo(echeanceMax) > 0) {
                echeanceMax = l.getMontant();
                numeroMax = l.getNumero();
            }
        }

        LocalDate premiere = cal.dates().get(0);
        LocalDate derniere = cal.dates().get(n - 1);
        Base baseAffichee = p.mode() == Mode.LINEAIRE ? Base.FORFAIT_360 : p.base();
        // Une seule échéance à terme : SAF garde la durée en mois dans le nombre d'échéances
        // (crédit 402/550703 : 5 « échéances » mensuelles, une seule ligne à 150 jours).
        boolean aTerme = p.mode() == Mode.IN_FINE;
        long plazo = baseAffichee == Base.REEL_365
                ? ChronoUnit.DAYS.between(p.miseEnPlace(), derniere)
                : (long) p.dureeMois() * JOURS_PAR_MOIS;

        return SimulationCreditDto.builder()
                .montant(montant)
                .tauxAnnuel(p.tauxAnnuelPct())
                .tauxMensuel(p.tauxAnnuelPct().divide(BigDecimal.valueOf(12), 4, RoundingMode.HALF_UP).stripTrailingZeros())
                .dureeMois(p.dureeMois())
                .differeMois(p.differeMois())
                .periodicite(aTerme ? Periodicite.ME.name() : p.periodicite().name())
                .periodiciteLibelle(aTerme ? "À terme" : p.periodicite().libelle)
                .moisParPeriode(aTerme ? p.dureeMois() : p.periodicite().mois)
                .nombreEcheances(n)
                .joursDiffere(cal.joursDiffere())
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
                        .cantCuotas(aTerme ? p.dureeMois() : n)
                        .perCuota(aTerme ? Periodicite.ME.name() : p.periodicite().name())
                        .tasaInteresAnnuelle(p.tauxAnnuelPct())
                        .tipCalendario(baseAffichee.tipCalendario)
                        .tipCuota(p.mode().tipCuota)
                        .fecInicioPlan(premiere)
                        .build())
                .alertes(List.of())
                .build();
    }

    /**
     * Une période d'un calendrier : sa date d'échéance, ses jours d'intérêts, et la part de ces
     * jours qui forme une période ordinaire (le reste est un différé).
     */
    public record Periode(LocalDate date, long jours, long joursOrdinaires) {
    }

    /**
     * Le capital et les intérêts de chaque échéance d'un calendrier donné : la règle d'argent
     * commune au simulateur et à la reconstitution d'un plan de SAF. Le calendrier (dates, jours)
     * est l'affaire de l'appelant ; rien ici ne dépend de la façon dont il a été construit.
     *
     * @param baseAnnuelle 360 ou 365 ; en linéaire l'appelant passe 360 et des jours forfaitaires
     */
    public static List<SimulationCreditDto.Ligne> echeances(BigDecimal montantCredit, BigDecimal tauxAnnuelPct,
                                                            Mode mode, int baseAnnuelle, List<Periode> periodes) {
        int n = periodes.size();
        BigDecimal montant = montantCredit.setScale(2, RoundingMode.HALF_UP);
        BigDecimal capitalParEcheance = montant.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
        BigDecimal annuite = mode == Mode.ANNUITE ? annuite(montant, tauxAnnuelPct, periodes, baseAnnuelle) : null;
        BigDecimal capitalRestant = montant;
        List<SimulationCreditDto.Ligne> lignes = new ArrayList<>(n);

        for (int k = 1; k <= n; k++) {
            Periode periode = periodes.get(k - 1);
            long jours = periode.jours();
            BigDecimal interet;
            BigDecimal capital;
            switch (mode) {
                case LINEAIRE -> {
                    // L'intérêt porte sur le montant initial, en mois forfaitaires
                    interet = EcheancierCalculateur.interetProrata(montant, tauxAnnuelPct, jours, baseAnnuelle);
                    capital = (k == n) ? capitalRestant : capitalParEcheance;
                }
                case ANNUITE -> {
                    // L'échéance est constante : le capital est ce qu'elle laisse après les intérêts.
                    // Les intérêts d'un différé s'y ajoutent, sans toucher au capital.
                    long joursOrdinaires = Math.min(periode.joursOrdinaires(), jours);
                    BigDecimal ordinaire = EcheancierCalculateur.interetProrata(capitalRestant, tauxAnnuelPct, joursOrdinaires, baseAnnuelle);
                    BigDecimal differe = EcheancierCalculateur.interetProrata(capitalRestant, tauxAnnuelPct, jours - joursOrdinaires, baseAnnuelle);
                    capital = (k == n) ? capitalRestant
                            : annuite.subtract(ordinaire).max(BigDecimal.ZERO).min(capitalRestant);
                    interet = ordinaire.add(differe);
                }
                case INTERETS_PERIODIQUES, IN_FINE -> {
                    // Le capital reste entier jusqu'au terme : chaque période ne paie que ses intérêts
                    interet = EcheancierCalculateur.interetProrata(capitalRestant, tauxAnnuelPct, jours, baseAnnuelle);
                    capital = (k == n) ? capitalRestant : BigDecimal.ZERO.setScale(2);
                }
                default -> {
                    interet = EcheancierCalculateur.interetProrata(capitalRestant, tauxAnnuelPct, jours, baseAnnuelle);
                    // La dernière échéance solde le capital (absorbe le reliquat d'arrondi)
                    capital = (k == n) ? capitalRestant : capitalParEcheance;
                }
            }
            BigDecimal apres = capitalRestant.subtract(capital);
            lignes.add(SimulationCreditDto.Ligne.builder()
                    .numero(k)
                    .dateEcheance(periode.date())
                    .jours(jours)
                    .capitalRestantAvant(capitalRestant)
                    .capital(capital)
                    .interet(interet)
                    .montant(capital.add(interet))
                    .capitalRestantApres(apres)
                    .build());
            capitalRestant = apres;
        }
        return lignes;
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
        // Poids d'une échéance pour 1 franc emprunté : part de capital + part d'assiette x T x J / (100 x B)
        double poidsMax = 0;
        double taux = p.tauxAnnuelPct().doubleValue() / 100d;
        int baseAnnuelle = baseAnnuelle(p);
        double annuiteParFranc = p.mode() == Mode.ANNUITE
                ? annuite(BigDecimal.ONE.movePointRight(9), p.tauxAnnuelPct(), periodes(cal), baseAnnuelle).doubleValue() / 1e9 : 0d;
        for (int k = 1; k <= n; k++) {
            double interets = taux * cal.jours()[k - 1] / baseAnnuelle;
            double poids = switch (p.mode()) {
                case LINEAIRE -> 1d / n + interets;
                case ANNUITE -> annuiteParFranc + (k == 1 ? taux * cal.joursDiffere() / baseAnnuelle : 0d);
                case INTERETS_PERIODIQUES, IN_FINE -> (k == n ? 1d : 0d) + interets;
                default -> 1d / n + (1d - (k - 1) / (double) n) * interets;
            };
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
        boolean forfait = p.mode() == Mode.LINEAIRE || p.base() == Base.FORFAIT_360;
        if (p.premiereEcheance() != null && !p.premiereEcheance().isAfter(p.miseEnPlace())) {
            throw new ValidationException("La première échéance doit être postérieure à la mise en place");
        }
        if (p.mode() == Mode.IN_FINE) {
            // Une seule échéance, au terme : ni périodicité ni différé n'ont de sens
            if (p.differeMois() > 0) {
                throw new ValidationException("Un crédit remboursé en une seule échéance n'a pas de différé : "
                        + "indiquez seulement la durée totale");
            }
            LocalDate terme = p.premiereEcheance() != null ? p.premiereEcheance() : p.miseEnPlace().plusMonths(p.dureeMois());
            long jours = !forfait ? ChronoUnit.DAYS.between(p.miseEnPlace(), terme)
                    : p.premiereEcheance() != null ? jours30360(p.miseEnPlace(), terme)
                    : (long) p.dureeMois() * JOURS_PAR_MOIS;
            if (jours <= 0) {
                throw new ValidationException("L'échéance doit être postérieure à la mise en place");
            }
            return new Calendrier(1, List.of(terme), new long[]{jours}, false, 0);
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
        boolean regleAgricole = p.agricole() && pas == 1 && p.differeMois() >= 1
                && p.premiereEcheance() == null && forfait;

        LocalDate premiere;
        if (p.premiereEcheance() != null) {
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
        // Ce qui, dans la première période, précède une période ordinaire : le différé
        long joursDiffere = 0;
        if (forfait) {
            joursDiffere = Math.max(0, jours[0] - (long) pas * JOURS_PAR_MOIS);
        } else {
            LocalDate debutOrdinaire = premiere.minusMonths(pas);
            if (debutOrdinaire.isAfter(p.miseEnPlace())) {
                joursDiffere = ChronoUnit.DAYS.between(p.miseEnPlace(), debutOrdinaire);
            }
        }
        return new Calendrier(n, dates, jours, regleAgricole, joursDiffere);
    }

    /** Seule la première période peut porter un différé en plus de sa durée ordinaire. */
    private static List<Periode> periodes(Calendrier cal) {
        List<Periode> periodes = new ArrayList<>(cal.nombreEcheances());
        for (int k = 1; k <= cal.nombreEcheances(); k++) {
            long jours = cal.jours()[k - 1];
            periodes.add(new Periode(cal.dates().get(k - 1), jours, k == 1 ? jours - cal.joursDiffere() : jours));
        }
        return periodes;
    }

    /** En linéaire, l'intérêt se compte en mois forfaitaires quel que soit le calendrier du crédit. */
    private static int baseAnnuelle(Parametres p) {
        return p.mode() == Mode.LINEAIRE ? Base.FORFAIT_360.baseAnnuelle : p.base().baseAnnuelle;
    }

    /**
     * L'échéance constante : le montant A qui ramène le capital à zéro à la dernière échéance,
     * quand chaque période porte K x T x J / B d'intérêts. Avec f = 1 + T x J / (100 x B) :
     * <pre>   K(k) = K(k-1) x f(k) - A   et   K(N) = 0   donnent   A = M x Π f(k) / Σ Π f(j > k)</pre>
     * En 30/360 les périodes sont égales et l'on retrouve l'annuité classique ; en jours réels
     * SAF résout sur les vraies dates (crédit 558/551746 : 1 375 059,58, pas 1 375 199,89).
     * Un différé n'entre pas dans cette équation : ses intérêts sont payés à part.
     */
    private static BigDecimal annuite(BigDecimal montant, BigDecimal tauxAnnuelPct, List<Periode> periodes, int baseAnnuelle) {
        MathContext mc = MathContext.DECIMAL128;
        BigDecimal produit = BigDecimal.ONE;
        BigDecimal somme = BigDecimal.ZERO;
        for (int k = periodes.size() - 1; k >= 0; k--) {
            Periode periode = periodes.get(k);
            long jours = Math.min(periode.joursOrdinaires(), periode.jours());
            BigDecimal facteur = BigDecimal.ONE.add(tauxAnnuelPct.multiply(BigDecimal.valueOf(jours))
                    .divide(BigDecimal.valueOf(100L * baseAnnuelle), mc));
            somme = somme.add(produit);
            produit = produit.multiply(facteur, mc);
        }
        return montant.multiply(produit, mc).divide(somme, 2, RoundingMode.HALF_UP);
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
