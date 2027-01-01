package io.digiservices.ecreditservice.utils;

import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto.Controle;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto.Source;
import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Mode;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Periode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.digiservices.ecreditservice.dto.ReconstitutionPlanDto.ATTENTION;
import static io.digiservices.ecreditservice.dto.ReconstitutionPlanDto.BLOQUANT;
import static io.digiservices.ecreditservice.dto.ReconstitutionPlanDto.OK;

/**
 * Reconstitution du plan de paiement d'un credit de SAF : l'apercu, sans ecriture.
 *
 * <p>C'est la regle du script {@code V3_6_Reconstitution_Insertion_Directe.sql} de la DSIG
 * (01/01/2027), portee ici section par section pour que digi et le script rendent le meme plan
 * au centime :</p>
 * <ul>
 *   <li>le plan est reconstitue EN ENTIER, de l'echeance 1 a la derniere ;</li>
 *   <li>l'echeance k tombe a FEC_APERTURA + differe + k periodes, la derniere a FEC_VENCIMIENTO ;</li>
 *   <li>MON_PRINCIPAL et MON_INT portent les previsions, SAL_PRINCIPAL et SAL_INT les restants dus ;</li>
 *   <li>ce qui a ete rembourse s'impute de la plus ancienne echeance a la plus recente ;</li>
 *   <li>une echeance sans restant du est a l'etat C, toute autre a l'etat A ;</li>
 *   <li>le solde du credit ne change pas : la somme des SAL_PRINCIPAL vaut MON_SALDO.</li>
 * </ul>
 *
 * <p>Le capital et les interets de chaque echeance viennent du moteur du simulateur
 * ({@link SimulateurCreditCalculateur#echeances}) : une seule regle d'argent pour simuler et pour
 * reconstituer. Le calendrier, lui, est celui du script : les dates partent de l'ouverture.</p>
 *
 * <p>Ce que cet apercu ne fait pas encore (lot 2) : le rapprochement avec la comptabilite. Les
 * remboursements retenus sont ceux de PR.PR_MOVIMIENTOS.</p>
 */
public final class ReconstitutionPlanCalculateur {

    static final String ETAT_OUVERT = "A";
    /** En dessous, un ecart est un arrondi. */
    static final BigDecimal SEUIL = new BigDecimal("1000");
    /** Le seul produit essaye avec le script, celui dont le compte de capital est connu. */
    static final String PRODUIT_ESSAYE = "7";
    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private ReconstitutionPlanCalculateur() {
    }

    /** Une echeance du contrat : la prevision, puis ce qui en a deja ete rembourse. */
    private static final class Prevue {
        int numero;
        LocalDate date;
        long jours;
        BigDecimal capital;
        BigDecimal interets;
        BigDecimal salCredito;
        BigDecimal capPaye = ZERO;
        BigDecimal intPaye = ZERO;
        String etat;
        boolean existe;
    }

    public static ReconstitutionPlanDto reconstituer(PlanCreditSafDto saf, Source source, LocalDate aujourdhui) {
        List<Controle> controles = new ArrayList<>();
        Map<String, String> types = saf.getTypesColonnes() == null ? Map.of() : saf.getTypesColonnes();
        List<String> colonnes = saf.getColonnes() == null ? List.of() : saf.getColonnes();
        List<Map<String, String>> plan = saf.getLignes() == null ? List.of() : saf.getLignes();

        // ------------------------------------------------------------------ 3. le credit
        String etatCredit = net(saf.getIndEstado());
        String perCuota = net(saf.getPerCuota()) == null ? null : net(saf.getPerCuota()).toUpperCase();
        String tipCuota = code(saf.getTipCuota());
        String tipCalendario = code(saf.getTipCalendario());
        BigDecimal monCredito = saf.getMonCredito();
        BigDecimal monSaldo = saf.getMonSaldo();
        BigDecimal taux = saf.getTasaInteres();
        Integer cantCuotas = saf.getCantCuotas();
        LocalDate miseEnPlace = saf.getFecApertura();
        LocalDate fecVencimiento = saf.getFecVencimiento();

        // ------------------------------------------------------------------ 4. ce qui existe deja
        Integer pas = perCuota == null ? null : switch (perCuota) {
            case "ME" -> 1;
            case "BI" -> 2;
            case "TR" -> 3;
            case "CU" -> 4;
            case "SE" -> 6;
            case "AN" -> 12;
            default -> null;
        };
        // Calendrier 2 = 30 jours par mois sur 360 ; 1 = jours reels sur 365 ; 4 = jours reels sur
        // 360. Le type d'echeance 7 (interets lineaires) compte toujours en mois forfaitaires.
        boolean forfait = "7".equals(tipCuota) || "2".equals(tipCalendario);
        Integer base = "7".equals(tipCuota) ? Integer.valueOf(360)
                : "2".equals(tipCalendario) ? Integer.valueOf(360)
                : "1".equals(tipCalendario) ? Integer.valueOf(365)
                : "4".equals(tipCalendario) ? Integer.valueOf(360) : null;

        int nbLignes = 0;
        int nbOuvertes = 0;
        int maxNum = 0;
        BigDecimal capitalOuvert = ZERO;
        Set<Integer> numeros = new HashSet<>();
        boolean numerotationFausse = false;
        Set<Integer> tousNumeros = new HashSet<>();
        LocalDate dateLigne0 = null;
        BigDecimal cuotaLigne0 = null;
        LocalDate dateLigne1 = null;
        for (Map<String, String> l : plan) {
            Integer num = entier(l, "NUM_CUOTA");
            if (num == null || num < 0 || !tousNumeros.add(num)) {
                numerotationFausse = true;
            }
            if (num == null) {
                continue;
            }
            LocalDate date = date(l, "FEC_CUOTA");
            if (num == 0) {
                if (date != null && (dateLigne0 == null || date.isBefore(dateLigne0))) {
                    dateLigne0 = date;
                }
                BigDecimal cuota = nombre(l, "MON_CUOTA");
                if (cuota != null && (cuotaLigne0 == null || cuota.compareTo(cuotaLigne0) > 0)) {
                    cuotaLigne0 = cuota;
                }
                continue;
            }
            nbLignes++;
            numeros.add(num);
            maxNum = Math.max(maxNum, num);
            if (ouverte(l)) {
                nbOuvertes++;
                capitalOuvert = capitalOuvert.add(zero(nombre(l, "SAL_PRINCIPAL")));
            }
            if (num == 1 && date != null && (dateLigne1 == null || date.isBefore(dateLigne1))) {
                dateLigne1 = date;
            }
        }
        int nbDistinctes = numeros.size();
        int derniereOuverteNonEchue = 0;
        for (Map<String, String> l : plan) {
            Integer num = entier(l, "NUM_CUOTA");
            LocalDate date = date(l, "FEC_CUOTA");
            if (num != null && num == maxNum && num >= 1 && ouverte(l) && date != null && !date.isBefore(aujourdhui)) {
                derniereOuverteNonEchue++;
            }
        }

        // Les remboursements : les mouvements du credit, lus par agence
        List<PlanCreditSafDto.Mouvement> mouvements = saf.getMouvements() == null ? List.of() : saf.getMouvements();
        BigDecimal capitalRecus = ZERO;
        BigDecimal interetsRecus = ZERO;
        for (PlanCreditSafDto.Mouvement m : mouvements) {
            capitalRecus = capitalRecus.add(zero(m.getMonPrincipal()));
            interetsRecus = interetsRecus.add(zero(m.getMonInt()));
        }
        BigDecimal capitalPaye = capitalRecus;
        BigDecimal interetsPayes = interetsRecus;

        // ------------------------------------------------------------------ 5. le calendrier du contrat
        Integer moisTotal = miseEnPlace == null || fecVencimiento == null ? null : mois(miseEnPlace, fecVencimiento);
        // Le differe, en mois, entre l'ouverture et la premiere periode ordinaire. Lu sur
        // l'echeance 1 du plan si elle existe ; sinon ce que la duree laisse apres CANT_CUOTAS periodes.
        Integer differeBrut = null;
        if ("4".equals(tipCuota)) {
            differeBrut = 0;
        } else if (pas != null && miseEnPlace != null && dateLigne1 != null) {
            differeBrut = mois(miseEnPlace, dateLigne1) - pas;
        } else if (pas != null && moisTotal != null && cantCuotas != null) {
            differeBrut = moisTotal - cantCuotas * pas;
        } else if (pas != null && saf.getPlazoCredito() != null && cantCuotas != null) {
            differeBrut = new BigDecimal(saf.getPlazoCredito()).divide(new BigDecimal("30.4"), 0, RoundingMode.HALF_UP).intValue()
                    - cantCuotas * pas;
        }
        int differe = differeBrut == null || differeBrut < 0 ? 0 : differeBrut;

        // Le nombre d'echeances que la duree du credit impose, pour que la derniere tombe a FEC_VENCIMIENTO
        Integer nDuree = null;
        if ("4".equals(tipCuota)) {
            nDuree = 1;
        } else if (moisTotal != null && pas != null && moisTotal - differe > 0 && (moisTotal - differe) % pas == 0) {
            nDuree = (moisTotal - differe) / pas;
        }
        Integer n = source == Source.DUREE && nDuree != null ? nDuree : cantCuotas;

        // ------------------------------------------------------------------ 6. controles avant calcul
        controles.add(c("D".equals(etatCredit) ? OK : BLOQUANT, "État du crédit",
                "IND_ESTADO = " + ouVide(etatCredit) + ". Seuls les crédits vivants (D) se reconstituent."));

        boolean typeTraite = tipCuota != null && Set.of("1", "2", "4", "5", "7").contains(tipCuota);
        controles.add(c(typeTraite ? OK : BLOQUANT, "Type d'échéance",
                "TIP_CUOTA = " + ouVide(tipCuota) + " : " + libelleTipCuota(tipCuota)));

        controles.add(c(base != null ? OK : BLOQUANT, "Calendrier",
                "TIP_CALENDARIO = " + ouVide(tipCalendario) + " : " + libelleCalendrier(base, forfait)));

        controles.add(c(pas != null ? OK : BLOQUANT, "Périodicité",
                "PER_CUOTA = " + ouVide(perCuota) + (pas == null
                        ? " : périodicité en jours ou inconnue, non traitée"
                        : " : une échéance tous les " + pas + " mois")));

        boolean parametresBons = taux != null && taux.signum() >= 0 && monCredito != null && monCredito.signum() > 0;
        controles.add(c(parametresBons ? OK : BLOQUANT, "Paramètres du crédit",
                "MON_CREDITO = " + ouVide(monCredito) + ", TASA_INTERES = " + ouVide(taux)
                        + ", différé = " + differe + " mois"));

        boolean dureeBonne = miseEnPlace != null && fecVencimiento != null && fecVencimiento.isAfter(miseEnPlace);
        controles.add(c(dureeBonne ? OK : BLOQUANT, "Durée du crédit",
                "FEC_APERTURA = " + jour(miseEnPlace) + ", FEC_VENCIMIENTO = " + jour(fecVencimiento) + ", soit "
                        + (moisTotal == null ? "?" : moisTotal) + " mois. Toutes les échéances doivent tomber dans cet intervalle."));

        boolean nombreBon = n != null && n >= 1 && n <= 1200;
        controles.add(c(nombreBon ? OK : BLOQUANT, "Nombre d'échéances",
                source == Source.DUREE && nDuree != null
                        ? n + " échéance(s), d'après la durée du contrat (CANT_CUOTAS = " + ouVide(cantCuotas) + ")."
                        : "CANT_CUOTAS = " + ouVide(cantCuotas) + "."));

        if (!"4".equals(tipCuota) && cantCuotas != null && !Objects.equals(nDuree, cantCuotas)) {
            controles.add(c(ATTENTION, "CANT_CUOTAS et durée du contrat",
                    nDuree == null
                            ? "La durée du contrat (" + (moisTotal == null ? "?" : moisTotal) + " mois, différé " + differe
                            + ") n'est pas un nombre entier de périodes : le nombre d'échéances ne peut pas en être déduit."
                            : "CANT_CUOTAS = " + cantCuotas + " alors que la durée du contrat impose " + nDuree
                            + " échéance(s). SAF réécrit CANT_CUOTAS lors d'un remboursement anticipé partiel : "
                            + "comparez l'aperçu avec l'autre source du nombre d'échéances."));
        }

        controles.add(c(nbLignes == nbDistinctes ? OK : BLOQUANT, "Doublons dans le plan",
                nbLignes + " ligne(s) pour " + nbDistinctes + " numéro(s) d'échéance distinct(s)."));

        if (n != null && maxNum > n) {
            controles.add(c(BLOQUANT, "Échéances au-delà du contrat",
                    "Le plan porte une échéance " + maxNum + " alors que le contrat n'en compte que " + n
                            + " : aucune ligne n'est jamais supprimée."));
        }

        boolean soldeBon = monSaldo != null && monCredito != null && monSaldo.signum() > 0 && monSaldo.compareTo(monCredito) <= 0;
        controles.add(c(soldeBon ? OK : BLOQUANT, "Solde du crédit",
                "MON_SALDO = " + ouVide(monSaldo) + " pour MON_CREDITO = " + ouVide(monCredito)
                        + " : capital déjà remboursé = " + capitalPaye + "."));

        if (monSaldo != null) {
            BigDecimal sansEcheance = monSaldo.subtract(capitalOuvert);
            boolean aReconstituer = sansEcheance.compareTo(SEUIL) > 0;
            controles.add(c(aReconstituer ? OK : ATTENTION, "Capital sans échéance",
                    "MON_SALDO " + monSaldo + " - capital des échéances ouvertes " + capitalOuvert + " = " + sansEcheance
                            + (aReconstituer ? "." : " : le plan porte déjà le solde, rien à reconstituer.")));
        }

        boolean rembBons = monCredito != null && monSaldo != null && capitalPaye.signum() >= 0 && interetsPayes.signum() >= 0
                && capitalPaye.compareTo(monCredito) <= 0 && monCredito.subtract(capitalPaye).compareTo(monSaldo) == 0;
        if (!rembBons) {
            controles.add(c(BLOQUANT, "Remboursements nets",
                    "Le capital des mouvements (" + capitalPaye + ") ne concorde pas avec le solde : MON_CREDITO - MON_SALDO = "
                            + (monCredito == null || monSaldo == null ? "?" : monCredito.subtract(monSaldo).toPlainString())
                            + ". Mouvement manquant, en double ou annulé : à instruire avant toute reconstitution."));
        }
        if ("4".equals(tipCuota) && n != null && n != 1) {
            controles.add(c(BLOQUANT, "Échéance unique", "TIP_CUOTA 4 exige CANT_CUOTAS = 1 (CANT_CUOTAS = " + n + ")."));
        }
        if (numerotationFausse) {
            controles.add(c(BLOQUANT, "Numérotation", "Le plan porte un numéro d'échéance en double, négatif ou vide."));
        }
        // SAF ne cree parfois que la ligne 1 a l'octroi et complete le plan plus tard (hypothese
        // non confirmee) : reconstituer le plan d'un credit jeune risquerait de heurter ce traitement.
        if (derniereOuverteNonEchue > 0) {
            controles.add(c(ATTENTION, "Crédit jeune",
                    "La dernière ligne du plan est ouverte et non échue : SAF complétera peut-être le plan lui-même."));
        }
        if (dateLigne0 != null && miseEnPlace != null && !dateLigne0.equals(miseEnPlace)) {
            controles.add(c(ATTENTION, "Ligne 0 et ouverture",
                    "La ligne 0 du plan est datée du " + jour(dateLigne0) + " et le crédit est ouvert le " + jour(miseEnPlace)
                            + " : les dates sont calculées depuis FEC_APERTURA."));
        }
        if (saf.getNbDeclencheurs() != null && saf.getNbDeclencheurs() > 0) {
            controles.add(c(ATTENTION, "Déclencheurs",
                    saf.getNbDeclencheurs() + " déclencheur(s) actif(s) sur PR.PR_PLAN_PAGOS : une écriture exécuterait leur code."));
        }
        if (saf.getNbColonnesAuto() != null && saf.getNbColonnesAuto() > 0) {
            controles.add(c(BLOQUANT, "Colonnes automatiques",
                    "PR.PR_PLAN_PAGOS porte " + saf.getNbColonnesAuto() + " colonne(s) automatique(s) : les lignes ne se recopient pas entières."));
        }
        if (!PRODUIT_ESSAYE.equals(code(saf.getTipCredito()))) {
            controles.add(c(ATTENTION, "Produit",
                    "TIP_CREDITO = " + ouVide(code(saf.getTipCredito())) + " : le script de référence n'a été essayé que sur le type "
                            + PRODUIT_ESSAYE + ". L'aperçu est calculé de la même façon, à vérifier sur ce produit."));
        }
        controles.add(c(ATTENTION, "Rapprochement comptable",
                "Non fait par l'aperçu : les remboursements retenus sont ceux de PR.PR_MOVIMIENTOS (transactions 4, 40, 5, 7 et 81)."));

        boolean calculable = controles.stream().noneMatch(x -> BLOQUANT.equals(x.getNiveau()));

        // ------------------------------------------------------------------ 7. le plan du contrat
        List<Prevue> prevues = new ArrayList<>();
        BigDecimal resteInterets = interetsPayes;
        if (calculable) {
            List<Periode> periodes = new ArrayList<>(n);
            for (int k = 1; k <= n; k++) {
                LocalDate fec;
                LocalDate debut;
                if ("4".equals(tipCuota)) {
                    // Une seule echeance, au terme du credit
                    fec = fecVencimiento;
                    debut = miseEnPlace;
                } else {
                    // Echeance k : ouverture + (differe + k periodes). Ses interets courent depuis l'echeance k - 1.
                    fec = miseEnPlace.plusMonths((long) differe + (long) k * pas);
                    debut = k == 1 ? miseEnPlace : miseEnPlace.plusMonths((long) differe + (long) (k - 1) * pas);
                }
                long jours;
                long joursOrdinaires;
                if (forfait) {
                    // 30 jours par mois ; sur des mois non entiers, decompte 30/360 au jour pres
                    int moisPeriode = mois(debut, fec);
                    jours = debut.plusMonths(moisPeriode).equals(fec) ? moisPeriode * 30L
                            : SimulateurCreditCalculateur.jours30360(debut, fec);
                    joursOrdinaires = pas * 30L;
                } else {
                    jours = ChronoUnit.DAYS.between(debut, fec);
                    joursOrdinaires = ChronoUnit.DAYS.between(fec.minusMonths(pas), fec);
                }
                // Une echeance unique n'a pas de periode ordinaire : toute sa duree porte interets
                if ("4".equals(tipCuota) || joursOrdinaires > jours) {
                    joursOrdinaires = jours;
                }
                periodes.add(new Periode(fec, jours, joursOrdinaires));
            }
            List<SimulationCreditDto.Ligne> calcul = SimulateurCreditCalculateur.echeances(
                    monCredito, taux, Mode.deTipCuota(tipCuota), base, periodes);

            // 7.4 Les restants dus : ce qui a deja ete rembourse s'impute de la plus ancienne
            //     echeance a la plus recente, capital d'un cote, interets de l'autre.
            BigDecimal resteCapital = capitalPaye;
            for (SimulationCreditDto.Ligne l : calcul) {
                Prevue p = new Prevue();
                p.numero = l.getNumero();
                p.date = l.getDateEcheance();
                p.jours = l.getJours();
                p.capital = l.getCapital();
                p.interets = l.getInteret();
                p.salCredito = l.getCapitalRestantApres();
                p.capPaye = resteCapital.min(p.capital);
                resteCapital = resteCapital.subtract(p.capPaye);
                p.intPaye = resteInterets.min(p.interets);
                resteInterets = resteInterets.subtract(p.intPaye);
                // 7.5 L'etat : C quand plus rien n'est du sur l'echeance, ouvert sinon
                p.etat = p.capital.compareTo(p.capPaye) == 0 && p.interets.compareTo(p.intPaye) == 0 ? "C" : ETAT_OUVERT;
                p.existe = numeros.contains(p.numero);
                prevues.add(p);
            }

            // 7.6 Controles sur le plan calcule
            LocalDate premiere = prevues.get(0).date;
            LocalDate derniere = prevues.get(prevues.size() - 1).date;
            boolean dansLaDuree = premiere.isAfter(miseEnPlace) && derniere.equals(fecVencimiento);
            controles.add(c(dansLaDuree ? OK : BLOQUANT, "Échéances dans la durée du crédit",
                    "Première échéance le " + jour(premiere) + ", dernière le " + jour(derniere) + ", pour un crédit du "
                            + jour(miseEnPlace) + " au " + jour(fecVencimiento) + ". "
                            + (derniere.isAfter(fecVencimiento) ? "Une échéance dépasse FEC_VENCIMIENTO : vérifier le contrat."
                            : derniere.isBefore(fecVencimiento) ? "La dernière échéance tombe avant FEC_VENCIMIENTO : vérifier le contrat."
                            : "La dernière échéance tombe à FEC_VENCIMIENTO.")));

            BigDecimal sommeCapital = ZERO;
            BigDecimal sommeRestant = ZERO;
            boolean capitalNegatif = false;
            boolean joursNuls = false;
            for (Prevue p : prevues) {
                sommeCapital = sommeCapital.add(p.capital);
                sommeRestant = sommeRestant.add(p.capital.subtract(p.capPaye));
                capitalNegatif |= p.capital.signum() < 0;
                joursNuls |= p.jours <= 0;
            }
            boolean memeSolde = sommeCapital.compareTo(monCredito) == 0 && sommeRestant.compareTo(monSaldo) == 0
                    && !capitalNegatif && !joursNuls;
            controles.add(c(memeSolde ? OK : BLOQUANT, "Même solde",
                    "Capital prévu " + sommeCapital + " (crédit " + monCredito + ") ; capital restant dû " + sommeRestant
                            + " (MON_SALDO " + monSaldo + ")."));

            if (resteInterets.signum() > 0) {
                controles.add(c(BLOQUANT, "Intérêts des mouvements au-delà des prévisions",
                        resteInterets + " d'intérêts reçus ne trouvent pas de prévision à couvrir (intérêts de retard, pénalités) : "
                                + "ils ne sont imputés sur aucune échéance."));
            }

            int enRetard = 0;
            BigDecimal capitalRetard = ZERO;
            BigDecimal interetsRetard = ZERO;
            for (Prevue p : prevues) {
                if (!"C".equals(p.etat) && p.date.isBefore(aujourdhui)) {
                    enRetard++;
                    capitalRetard = capitalRetard.add(p.capital.subtract(p.capPaye));
                    interetsRetard = interetsRetard.add(p.interets.subtract(p.intPaye));
                }
            }
            controles.add(c(enRetard == 0 ? OK : ATTENTION, "Échéances ouvertes déjà passées",
                    enRetard + " échéance(s) ouverte(s) ont une date antérieure à aujourd'hui"
                            + (enRetard == 0 ? "." : " : elles seraient en retard dès l'écriture (capital " + capitalRetard
                            + ", intérêts " + interetsRetard + ").")));

            int datesChangees = 0;
            int premiereChangee = 0;
            int derniereChangee = 0;
            for (Prevue p : prevues) {
                Map<String, String> l = ligne(plan, p.numero);
                if (l != null && !Objects.equals(date(l, "FEC_CUOTA"), p.date)) {
                    datesChangees++;
                    premiereChangee = premiereChangee == 0 ? p.numero : premiereChangee;
                    derniereChangee = p.numero;
                }
            }
            if (datesChangees > 0) {
                controles.add(c(ATTENTION, "Dates des lignes présentes",
                        datesChangees + " ligne(s) du plan actuel changent de date (échéances " + premiereChangee + " à "
                                + derniereChangee + ") : jour d'échéance choisi à l'octroi, prorogation, ou plan d'un autre crédit."));
            }
        }

        // ------------------------------------------------------------------ 8. les lignes au format de la table
        // Une echeance deja presente garde sa propre ligne : seules les colonnes de la regle changent.
        // Une echeance manquante part d'une ligne modele du credit (la derniere echeance, a defaut
        // la ligne 0) pour les colonnes que la regle ne calcule pas.
        Map<String, String> modele = plan.stream()
                .filter(l -> entier(l, "NUM_CUOTA") != null)
                .min(Comparator.<Map<String, String>, Integer>comparing(l -> entier(l, "NUM_CUOTA") >= 1 ? 0 : 1)
                        .thenComparing(l -> -entier(l, "NUM_CUOTA")))
                .map(LinkedHashMap::new)
                .orElse(null);
        if (modele == null && calculable) {
            modele = modeleParDefaut(colonnes, saf, miseEnPlace, tipCuota, taux, perCuota);
            controles.add(c(ATTENTION, "Aucune ligne modèle",
                    "Le crédit n'a aucune ligne au plan : les colonnes techniques (TIP_COMISION, POR_COMISION, PER_INT...) "
                            + "prennent les valeurs par défaut du classeur de l'Opérationnel."));
        }
        boolean lignesAAjouter = prevues.stream().anyMatch(p -> !p.existe);
        if (modele != null && lignesAAjouter && (nonNul(modele, "MON_COMISION") || nonNul(modele, "MON_POLIZA") || nonNul(modele, "MON_AHORRO"))) {
            controles.add(c(BLOQUANT, "Commission, assurance, épargne",
                    "La ligne modèle (échéance " + modele.get("NUM_CUOTA") + ") porte une commission, une assurance ou une épargne : "
                            + "les échéances ajoutées les reprendraient telles quelles. À vérifier."));
        }

        BigDecimal capitalParEcheance = calculable ? monCredito.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP) : null;
        List<Map<String, String>> nouveau = new ArrayList<>();
        Map<Integer, String> actions = new LinkedHashMap<>();
        if (calculable) {
            for (Prevue p : prevues) {
                Map<String, String> avant = ligne(plan, p.numero);
                Map<String, String> l = new LinkedHashMap<>(avant != null ? avant : modele);
                Map<String, String> vu = avant != null ? avant : modele;      // les valeurs d'avant la mise a jour
                boolean memeDate = p.existe && Objects.equals(date(vu, "FEC_CUOTA"), p.date);
                boolean etaitFermee = p.existe && "C".equals(net(vu.get("IND_ESTADO")));
                l.put("NUM_CUOTA", String.valueOf(p.numero));
                l.put("FEC_CUOTA", iso(p.date));
                l.put("FEC_REAL_CUOTA", memeDate ? vu.get("FEC_REAL_CUOTA") : iso(p.date));
                l.put("DIA_PAGO", String.format("%02d", p.date.getDayOfMonth()));
                l.put("TIP_CUOTA", tipCuota);
                l.put("TAS_INT", taux.toPlainString());
                l.put("DIA_INT", String.valueOf(p.jours));
                l.put("DIA_PRINCIPAL", String.valueOf(p.jours));
                // les previsions
                l.put("MON_PRINCIPAL", p.capital.toPlainString());
                l.put("MON_INT", p.interets.toPlainString());
                l.put("MON_CUOTA", p.capital.add(p.interets).toPlainString());
                l.put("SAL_CREDITO", p.salCredito.toPlainString());
                // les restants dus
                l.put("SAL_PRINCIPAL", p.capital.subtract(p.capPaye).toPlainString());
                l.put("SAL_INT", p.interets.subtract(p.intPaye).toPlainString());
                l.put("IND_ESTADO", p.etat);
                // Une echeance soldee garde sa date de paiement et son recu ; aucune date ni aucun
                // numero de recu n'est invente
                boolean fermee = "C".equals(p.etat);
                l.put("FEC_CANCELACION", fermee && etaitFermee ? vu.get("FEC_CANCELACION") : null);
                l.put("NUM_RECIBO", fermee && etaitFermee ? vu.get("NUM_RECIBO") : " ");
                l.put("FEC_ULT_PAGO_MORA", p.existe && fermee ? vu.get("FEC_ULT_PAGO_MORA") : null);
                l.put("FEC_PRORROGA", p.existe ? vu.get("FEC_PRORROGA") : null);
                l.put("SAL_COMISION", p.existe ? vu.get("SAL_COMISION") : vu.get("MON_COMISION"));
                l.put("SAL_POLIZA", p.existe ? vu.get("SAL_POLIZA") : vu.get("MON_POLIZA"));
                l.put("DIA_PENDIENTES_INT", p.existe ? vu.get("DIA_PENDIENTES_INT") : "0");
                l.put("DIA_PENDIENTES_PRINCIPAL", p.existe ? vu.get("DIA_PENDIENTES_PRINCIPAL") : "0");
                l.put("DIA_PENDIENTES_COMISION", p.existe ? vu.get("DIA_PENDIENTES_COMISION") : "0");
                nouveau.add(ordonner(l, colonnes));
                actions.put(p.numero, p.existe ? "MISE_A_JOUR" : "AJOUTEE");
            }

            // La ligne 0 porte dans MON_CUOTA le capital a payer par echeance. Si elle existe, seule
            // cette colonne change ; si elle manque elle est creee (SAL_CREDITO = montant octroye).
            Map<String, String> ligne0 = ligne(plan, 0);
            if (ligne0 != null) {
                Map<String, String> l = new LinkedHashMap<>(ligne0);
                l.put("MON_CUOTA", capitalParEcheance.toPlainString());
                nouveau.add(0, ordonner(l, colonnes));
                actions.put(0, "LIGNE_0");
                if (cuotaLigne0 == null || cuotaLigne0.compareTo(capitalParEcheance) != 0) {
                    controles.add(c(ATTENTION, "Ligne 0",
                            "MON_CUOTA de la ligne 0 passe de " + ouVide(cuotaLigne0) + " à " + capitalParEcheance
                                    + " : le capital à payer par échéance (MON_CREDITO / " + n + ")."));
                }
            } else {
                Map<String, String> l = new LinkedHashMap<>(modele);
                l.put("NUM_CUOTA", "0");
                l.put("FEC_CUOTA", iso(miseEnPlace));
                l.put("FEC_REAL_CUOTA", iso(miseEnPlace));
                l.put("DIA_PAGO", String.format("%02d", miseEnPlace.getDayOfMonth()));
                l.put("TIP_CUOTA", tipCuota);
                l.put("TAS_INT", taux.toPlainString());
                l.put("MON_CUOTA", capitalParEcheance.toPlainString());
                for (String col : List.of("MON_PRINCIPAL", "MON_INT", "MON_COMISION", "MON_POLIZA", "SAL_PRINCIPAL", "SAL_INT",
                        "SAL_COMISION", "SAL_POLIZA", "DIA_INT", "DIA_PRINCIPAL", "DIA_PENDIENTES_INT",
                        "DIA_PENDIENTES_PRINCIPAL", "DIA_PENDIENTES_COMISION")) {
                    l.put(col, "0");
                }
                l.put("SAL_CREDITO", monCredito.toPlainString());
                l.put("FEC_CANCELACION", null);
                l.put("FEC_ULT_PAGO_MORA", null);
                l.put("FEC_PRORROGA", null);
                l.put("NUM_RECIBO", " ");
                l.put("IND_ESTADO", ETAT_OUVERT);
                nouveau.add(0, ordonner(l, colonnes));
                actions.put(0, "LIGNE_0_CREEE");
                controles.add(c(ATTENTION, "Ligne 0",
                        "Le plan n'avait pas de ligne 0 : elle est créée à la date d'ouverture, avec SAL_CREDITO = MON_CREDITO "
                                + "et MON_CUOTA = capital par échéance."));
            }

            // ---------------------------------------------------------------- 9. controles du plan final
            boolean planFaux = nouveau.size() != n + 1;
            boolean sansDate = false;
            for (Map<String, String> l : nouveau) {
                Integer num = entier(l, "NUM_CUOTA");
                if (num == null || num < 0 || num > n) {
                    planFaux = true;
                    continue;
                }
                if (num > 0) {
                    BigDecimal salP = nombre(l, "SAL_PRINCIPAL");
                    BigDecimal salI = nombre(l, "SAL_INT");
                    planFaux |= salP == null || salI == null || salP.signum() < 0 || salI.signum() < 0
                            || nombre(l, "MON_CUOTA").compareTo(nombre(l, "MON_PRINCIPAL").add(nombre(l, "MON_INT"))) != 0;
                    sansDate |= "C".equals(net(l.get("IND_ESTADO"))) && l.get("FEC_CANCELACION") == null;
                }
            }
            if (planFaux) {
                controles.add(c(BLOQUANT, "Plan final", "Nombre de lignes, numérotation ou montants invalides."));
            }
            if (sansDate) {
                controles.add(c(BLOQUANT, "Dates de clôture",
                        "L'imputation solde une échéance qui n'était pas fermée dans le plan actuel : sa date de paiement "
                                + "n'est pas connue, et aucune date n'est inventée."));
            }
        }

        // ------------------------------------------------------------------ resultat
        List<ReconstitutionPlanDto.Ligne> actuel = plan.stream()
                .sorted(Comparator.comparing(l -> entier(l, "NUM_CUOTA") == null ? -1 : entier(l, "NUM_CUOTA")))
                .map(l -> versLigne(l, null, null, false))
                .toList();
        List<ReconstitutionPlanDto.Ligne> reconstitue = new ArrayList<>();
        int ajoutees = 0;
        int modifiees = 0;
        for (Map<String, String> l : nouveau) {
            Integer num = entier(l, "NUM_CUOTA");
            Prevue p = prevues.stream().filter(x -> x.numero == num).findFirst().orElse(null);
            String action = actions.get(num);
            Map<String, String> avant = ligne(plan, num);
            boolean modifiee = avant == null || !memeLigne(avant, l, colonnes, types);
            if ("AJOUTEE".equals(action) || "LIGNE_0_CREEE".equals(action)) {
                ajoutees++;
            } else if (modifiee) {
                modifiees++;
            }
            reconstitue.add(versLigne(l, p, action, modifiee));
        }

        List<Controle> tries = new ArrayList<>(controles);
        tries.sort(Comparator.comparingInt(x -> BLOQUANT.equals(x.getNiveau()) ? 0 : ATTENTION.equals(x.getNiveau()) ? 1 : 2));
        int nbBloquants = (int) tries.stream().filter(x -> BLOQUANT.equals(x.getNiveau())).count();
        int nbAttentions = (int) tries.stream().filter(x -> ATTENTION.equals(x.getNiveau())).count();

        return ReconstitutionPlanDto.builder()
                .credit(ReconstitutionPlanDto.Credit.builder()
                        .codEmpresa(saf.getCodEmpresa()).codAgencia(saf.getCodAgencia()).desAgencia(saf.getDesAgencia())
                        .numCredito(saf.getNumCredito()).codCliente(saf.getCodCliente()).nomCliente(saf.getNomCliente())
                        .tipCredito(code(saf.getTipCredito())).desTipCredito(saf.getDesTipCredito())
                        .indEstado(etatCredit).monCredito(monCredito).monSaldo(monSaldo).tasaInteres(taux)
                        .cantCuotas(cantCuotas).perCuota(perCuota)
                        .tipCuota(tipCuota).tipCuotaLibelle(libelleTipCuota(tipCuota))
                        .tipCalendario(tipCalendario).calendrierLibelle(libelleCalendrier(base, forfait))
                        .plazoCredito(saf.getPlazoCredito()).fecApertura(miseEnPlace).fecVencimiento(fecVencimiento)
                        .build())
                .remboursements(ReconstitutionPlanDto.Remboursements.builder()
                        .lignesAuPlan(nbLignes).echeancesFermees(nbLignes - nbOuvertes).echeancesOuvertes(nbOuvertes)
                        .capitalOuvert(capitalOuvert).nbMouvements(mouvements.size())
                        .capitalDesMouvements(capitalRecus).interetsDesMouvements(interetsRecus)
                        .capitalAttendu(monCredito == null || monSaldo == null ? null : monCredito.subtract(monSaldo))
                        .build())
                .source(source == Source.DUREE && nDuree != null ? Source.DUREE : Source.CANT_CUOTAS)
                .echeancesRetenues(n).echeancesSelonDuree(nDuree).differeMois(differe)
                .capitalParEcheance(capitalParEcheance)
                .controles(tries).nbBloquants(nbBloquants).nbAttentions(nbAttentions).calculable(calculable)
                .planActuel(actuel).planReconstitue(reconstitue)
                .lignesAjoutees(ajoutees).lignesModifiees(modifiees)
                .colonnes(colonnes).typesColonnes(types).lignesCompletes(nouveau)
                .mouvements(mouvements).luLe(saf.getLuLe())
                .build();
    }

    // ====================================================================================== aides

    private static Controle c(String niveau, String controle, String constat) {
        return Controle.builder().niveau(niveau).controle(controle).constat(constat).build();
    }

    /** Nombre de mois entre deux dates, a la maniere de DATEDIFF(MONTH) : seuls le mois et l'annee comptent. */
    static int mois(LocalDate debut, LocalDate fin) {
        return (fin.getYear() - debut.getYear()) * 12 + fin.getMonthValue() - debut.getMonthValue();
    }

    private static String net(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** Un code de SAF lu comme un nombre peut arriver « 2.00 » : il se compare comme « 2 ». */
    static String code(String s) {
        String t = net(s);
        if (t == null || !t.matches("-?\\d+\\.0+")) {
            return t;
        }
        return t.substring(0, t.indexOf('.'));
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    static BigDecimal nombre(Map<String, String> ligne, String colonne) {
        String v = ligne == null ? null : net(ligne.get(colonne));
        if (v == null) {
            return null;
        }
        try {
            return new BigDecimal(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Integer entier(Map<String, String> ligne, String colonne) {
        BigDecimal v = nombre(ligne, colonne);
        return v == null ? null : v.intValue();
    }

    static LocalDate date(Map<String, String> ligne, String colonne) {
        String v = ligne == null ? null : net(ligne.get(colonne));
        if (v == null) {
            return null;
        }
        try {
            return v.length() > 10 ? LocalDateTime.parse(v).toLocalDate() : LocalDate.parse(v);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Une date ecrite comme ebanking les rend : minuit du jour. */
    static String iso(LocalDate d) {
        return d == null ? null : d.atStartOfDay().toString();
    }

    private static boolean ouverte(Map<String, String> ligne) {
        String etat = net(ligne.get("IND_ESTADO"));
        return etat != null && !"C".equals(etat);
    }

    private static boolean nonNul(Map<String, String> ligne, String colonne) {
        BigDecimal v = nombre(ligne, colonne);
        return v != null && v.signum() != 0;
    }

    private static Map<String, String> ligne(List<Map<String, String>> plan, Integer numero) {
        if (numero == null) {
            return null;
        }
        for (Map<String, String> l : plan) {
            if (numero.equals(entier(l, "NUM_CUOTA"))) {
                return l;
            }
        }
        return null;
    }

    /** La ligne dans l'ordre des colonnes de la table ; une colonne inconnue de la table n'est pas ajoutee. */
    private static Map<String, String> ordonner(Map<String, String> ligne, List<String> colonnes) {
        if (colonnes.isEmpty()) {
            return ligne;
        }
        Map<String, String> ordonnee = new LinkedHashMap<>();
        for (String col : colonnes) {
            ordonnee.put(col, ligne.get(col));
        }
        return ordonnee;
    }

    private static boolean memeLigne(Map<String, String> a, Map<String, String> b, List<String> colonnes, Map<String, String> types) {
        for (String col : colonnes.isEmpty() ? a.keySet() : colonnes) {
            String va = a.get(col);
            String vb = b.get(col);
            String type = types.get(col);
            boolean meme;
            if (PlanCreditSafDto.TYPE_NOMBRE.equals(type)) {
                BigDecimal na = nombre(a, col);
                BigDecimal nb = nombre(b, col);
                meme = na == null || nb == null ? na == nb : na.compareTo(nb) == 0;
            } else if (PlanCreditSafDto.TYPE_DATE.equals(type)) {
                meme = Objects.equals(date(a, col), date(b, col));
            } else {
                meme = Objects.equals(va == null ? null : va.stripTrailing(), vb == null ? null : vb.stripTrailing());
            }
            if (!meme) {
                return false;
            }
        }
        return true;
    }

    /** Aucune ligne au plan : les valeurs par defaut du classeur Simulateur_PLAN_PAGOS de l'Operationnel. */
    private static Map<String, String> modeleParDefaut(List<String> colonnes, PlanCreditSafDto saf, LocalDate miseEnPlace,
                                                      String tipCuota, BigDecimal taux, String perCuota) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String col : colonnes) {
            m.put(col, null);
        }
        m.put("COD_EMPRESA", saf.getCodEmpresa());
        m.put("COD_AGENCIA", saf.getCodAgencia());
        m.put("NUM_CREDITO", String.valueOf(saf.getNumCredito()));
        m.put("NUM_CUOTA", "0");
        m.put("FEC_CUOTA", iso(miseEnPlace));
        m.put("FEC_REAL_CUOTA", iso(miseEnPlace));
        m.put("DIA_PAGO", "00");
        m.put("TIP_CUOTA", tipCuota);
        for (String col : List.of("MON_CUOTA", "MON_PRINCIPAL", "MON_INT", "MON_COMISION", "SAL_PRINCIPAL", "SAL_INT",
                "SAL_COMISION", "SAL_CREDITO", "DIA_INT", "DIA_PENDIENTES_INT", "MON_POLIZA", "SAL_POLIZA", "POR_COMISION",
                "DIA_PRINCIPAL", "DIA_PENDIENTES_PRINCIPAL", "DIA_COMISION", "DIA_PENDIENTES_COMISION", "MON_AHORRO")) {
            m.put(col, "0");
        }
        m.put("TAS_INT", taux == null ? null : taux.toPlainString());
        m.put("TIP_COMISION", "A");
        m.put("PER_CUOTA", perCuota);
        m.put("PER_INT", perCuota);
        m.put("PER_COMISION", perCuota);
        m.put("IND_ESTADO", ETAT_OUVERT);
        m.put("NUM_RECIBO", " ");
        return m;
    }

    private static ReconstitutionPlanDto.Ligne versLigne(Map<String, String> l, Prevue p, String action, boolean modifiee) {
        return ReconstitutionPlanDto.Ligne.builder()
                .numCuota(entier(l, "NUM_CUOTA")).fecCuota(date(l, "FEC_CUOTA")).indEstado(net(l.get("IND_ESTADO")))
                .diaInt(nombre(l, "DIA_INT")).monPrincipal(nombre(l, "MON_PRINCIPAL")).monInt(nombre(l, "MON_INT"))
                .monCuota(nombre(l, "MON_CUOTA")).salPrincipal(nombre(l, "SAL_PRINCIPAL")).salInt(nombre(l, "SAL_INT"))
                .salCredito(nombre(l, "SAL_CREDITO")).fecCancelacion(date(l, "FEC_CANCELACION"))
                .numRecibo(net(l.get("NUM_RECIBO")))
                .capitalRembourse(p == null ? null : p.capPaye).interetsRembourses(p == null ? null : p.intPaye)
                .action(action).modifiee(modifiee)
                .build();
    }

    private static String ouVide(Object v) {
        return v == null ? "(vide)" : v instanceof BigDecimal b ? b.toPlainString() : v.toString();
    }

    private static String jour(LocalDate d) {
        return d == null ? "(vide)" : d.format(JOUR);
    }

    static String libelleTipCuota(String tipCuota) {
        if (tipCuota == null) {
            return "type non traité";
        }
        return switch (tipCuota) {
            case "1" -> "capital constant, intérêts sur le capital restant dû";
            case "7" -> "capital constant, intérêts linéaires sur le montant initial";
            case "2" -> "échéance constante";
            case "5" -> "intérêts à chaque échéance, capital à la dernière";
            case "4" -> "une seule échéance à terme";
            default -> "type non traité";
        };
    }

    static String libelleCalendrier(Integer base, boolean forfait) {
        if (base == null) {
            return "calendrier non traité";
        }
        return forfait ? "30 jours par mois, année de 360 jours" : "jours réels, année de " + base + " jours";
    }
}
