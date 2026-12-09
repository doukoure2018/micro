package io.digiservices.ecreditservice.dto;

import io.digiservices.clients.portefeuille.PortefeuilleCreditDto;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Portefeuille a risque par agent et par produit (proposition DSIG du 29/10/2026).
 *
 * <p>Une seule definition du PAR dans la plateforme, celle du bandeau et de la declaration
 * BCRG : un credit en cours entre dans le PAR 30 quand sa plus ancienne echeance impayee a
 * trente jours ou plus a la date de lecture, et c'est tout son capital restant du qui compte.
 * Le PAR 90 suit la meme regle a quatre-vingt-dix jours.</p>
 *
 * <p>Lot 1 : un point de service lu en direct. Lot 2 : le reseau par produit en une requete
 * SAF, la photo de la nuit pour les agents au-dela d'un point de service, les familles de
 * produits et les seuils parametrables.</p>
 */
public final class PortefeuilleRisqueDtos {

    private PortefeuilleRisqueDtos() {
    }

    /** Code de rubrique dans la matrice d'habilitations (V190). */
    public static final String RUBRIQUE = "PORTEFEUILLE_RISQUE";

    /** Cle de la ligne « Non affecte » dans le tableau par agent. */
    public static final String NON_AFFECTE = "NON_AFFECTE";

    /** Famille par defaut d'un type de credit que personne n'a encore classe. */
    public static final String FAMILLE_AUTRES = "Autres";

    // ------------------------------------------------------------------ tranches de retard

    /**
     * Les deux lectures du retard, et pourquoi elles coexistent (demande du 09/12/2026).
     *
     * <p><b>PAR N (cumule)</b> : encours des credits dont la plus ancienne echeance impayee a N
     * jours OU PLUS. C'est la definition de la BCRG et du bandeau : un credit a 100 jours de
     * retard est dans le PAR 30, le PAR 60 ET le PAR 90. Les PAR ne s'additionnent donc pas, et
     * PAR 30 + portefeuille a jour ne redonne pas l'encours (il manque les retards de 1 a 29 j).</p>
     *
     * <p><b>Tranches exclusives (balance agee)</b> : chaque credit est dans UNE seule tranche selon
     * son retard — a jour, 1 a 29 j, 30 a 89 j, 90 a 119 j, 120 a 179 j, 180 a 711 j, 712 j et
     * plus : le decoupage du rapport de la Direction (30-90, 90-120, 120-180, 180-712), ecrit sans
     * chevauchement de bornes, plus les trois tranches qui bouclent la somme. La somme des tranches
     * redonne exactement l'encours, et la somme des tranches a partir de 30 j redonne le PAR 30.
     * Elles se deduisent des cumuls par difference, ce qui garantit la coherence des deux lectures
     * sans second calcul. Le PAR 60 reste un cumul affiche, sans tranche propre (aucune decision
     * ne tombe a 60 jours).</p>
     */
    public static final int[] BORNES_PAR = {30, 60, 90, 120, 180, 712};

    /** Debuts des tranches exclusives en retard, du premier jour a la derniere borne (sans 60, voir ci-dessus). */
    public static final int[] DEBUTS_TRANCHES = {1, 30, 90, 120, 180, 712};

    /** Cle de la tranche « a jour » (aucune echeance impayee) dans les filtres et la ventilation. */
    public static final String TRANCHE_A_JOUR = "AJOUR";

    /** Cle d'une tranche exclusive : {@code R30} = de 30 a 59 jours, {@code R712} = 712 jours et plus. */
    public static String cleTranche(int debut) {
        return "R" + debut;
    }

    /** Borne de fin exclue d'une tranche qui commence a {@code debut}, null pour la derniere. */
    public static Integer finTranche(int debut) {
        for (int i = 0; i < DEBUTS_TRANCHES.length; i++) {
            if (DEBUTS_TRANCHES[i] == debut) {
                return i + 1 < DEBUTS_TRANCHES.length ? DEBUTS_TRANCHES[i + 1] : null;
            }
        }
        throw new IllegalArgumentException("Tranche inconnue : " + debut);
    }

    public static String libelleTranche(int debut) {
        Integer fin = finTranche(debut);
        return fin == null ? debut + " j et plus" : debut + " à " + (fin - 1) + " j";
    }

    /** Une tranche exclusive de la balance agee d'une ligne. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TrancheDto {
        private String cle;        // AJOUR, R1, R30, R60, R90, R120, R180, R712 — aussi le filtre de la liste des credits
        private String libelle;    // « À jour », « 1 à 29 j », …, « 712 j et plus »
        private Integer debut;     // premier jour de retard compris, null pour « a jour »
        private Integer fin;       // dernier jour de retard compris, null pour la derniere tranche
        private long nbCredits;
        private BigDecimal encours;
        private BigDecimal taux;   // part de l'encours de la ligne, en pourcentage
    }

    /**
     * Une ligne de ventilation : un produit, une famille, un agent, un croisement agent x
     * produit, ou un niveau de la hierarchie (delegation, agence, point de service). Les champs
     * d'identite non concernes restent nuls.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LigneRisqueDto {
        private String cle;                 // identifiant stable pour l'ecran
        private String libelle;
        private Long tipCredito;            // type de credit SAF, null pour une ligne agent ou niveau
        private String famille;             // famille du produit (table portefeuille_produit_famille), « Autres » sinon
        private String libelleCourt;        // libelle court du produit choisi par la Direction de l'exploitation
        private String produit;             // libelle SAF du produit, sur une ligne de croisement agent x produit
        private Long agentUserId;           // gestionnaire designe digi, null pour une ligne produit ou « Non affecte »
        private boolean nonAffecte;         // la ligne des credits sans gestionnaire designe
        private Boolean disponible;         // agent encore actif et rattache a ce point de service (lignes agent)
        private String niveau;              // DELEGATION, AGENCE ou PS pour une ligne de la hierarchie
        private Long id;                    // identifiant digi de la delegation ou de l'agence
        private String code;                // code SAF du point de service (ligne PS)
        private String rattachement;        // agence d'un PS, delegation d'une agence
        private Integer nbPointsService;    // points de service portes par la ligne de niveau
        private long nbCredits;
        private BigDecimal encours;
        private long nbEnRetard;
        private BigDecimal impaye;          // capital + interets echus impayes
        private BigDecimal encoursPar30;
        private long nbPar30;
        private BigDecimal tauxPar30;       // en pourcentage, 2 decimales
        private BigDecimal encoursPar60;
        private long nbPar60;
        private BigDecimal tauxPar60;
        private BigDecimal encoursPar90;
        private long nbPar90;
        private BigDecimal tauxPar90;
        private BigDecimal encoursPar120;
        private long nbPar120;
        private BigDecimal tauxPar120;
        private BigDecimal encoursPar180;
        private long nbPar180;
        private BigDecimal tauxPar180;
        private BigDecimal encoursPar712;
        private long nbPar712;
        private BigDecimal tauxPar712;
        /** Encours des credits en retard d'au moins un jour : encours − encoursRetard = portefeuille a jour. */
        private BigDecimal encoursRetard;
        /**
         * Balance agee de la ligne : huit tranches exclusives dont la somme redonne l'encours.
         * Deduite des cumuls dans {@link #figerTaux()}. Nulle quand la source ne porte pas les
         * tranches 180 et 712 (photo prise avant la V235) : l'ecran le dit plutot que d'afficher
         * un « a jour » gonfle de tout le retard.
         */
        private List<TrancheDto> ventilation;
        /** Faux pour une ligne lue dans une photo anterieure a la V235 (PAR 180, PAR 712 et balance agee inconnus). */
        @Builder.Default
        private boolean tranchesEtendues = true;
        private long nbContentieuxDeclares; // dossiers que le DA a passes au contentieux dans digi (V166), restes dans la base
        private BigDecimal seuilPar30;      // seuil propre a la famille du produit, sinon null = seuil general
        private BigDecimal seuilPar90;

        public static LigneRisqueDto vide(String cle, String libelle) {
            return LigneRisqueDto.builder().cle(cle).libelle(libelle)
                    .encours(BigDecimal.ZERO).impaye(BigDecimal.ZERO).encoursRetard(BigDecimal.ZERO)
                    .encoursPar30(BigDecimal.ZERO).encoursPar60(BigDecimal.ZERO)
                    .encoursPar90(BigDecimal.ZERO).encoursPar120(BigDecimal.ZERO)
                    .encoursPar180(BigDecimal.ZERO).encoursPar712(BigDecimal.ZERO)
                    .tauxPar30(BigDecimal.ZERO).tauxPar60(BigDecimal.ZERO)
                    .tauxPar90(BigDecimal.ZERO).tauxPar120(BigDecimal.ZERO)
                    .tauxPar180(BigDecimal.ZERO).tauxPar712(BigDecimal.ZERO)
                    .build();
        }

        /** Ajoute les sommes d'une autre ligne (jamais les taux, qui se refont a la fin). */
        public void ajouter(LigneRisqueDto autre) {
            nbCredits += autre.nbCredits;
            encours = encours.add(nvl(autre.encours));
            nbEnRetard += autre.nbEnRetard;
            impaye = impaye.add(nvl(autre.impaye));
            encoursRetard = nvl(encoursRetard).add(nvl(autre.encoursRetard));
            encoursPar30 = encoursPar30.add(nvl(autre.encoursPar30));
            nbPar30 += autre.nbPar30;
            encoursPar60 = encoursPar60.add(nvl(autre.encoursPar60));
            nbPar60 += autre.nbPar60;
            encoursPar90 = encoursPar90.add(nvl(autre.encoursPar90));
            nbPar90 += autre.nbPar90;
            encoursPar120 = encoursPar120.add(nvl(autre.encoursPar120));
            nbPar120 += autre.nbPar120;
            encoursPar180 = nvl(encoursPar180).add(nvl(autre.encoursPar180));
            nbPar180 += autre.nbPar180;
            encoursPar712 = nvl(encoursPar712).add(nvl(autre.encoursPar712));
            nbPar712 += autre.nbPar712;
            tranchesEtendues = tranchesEtendues && autre.tranchesEtendues;
            nbContentieuxDeclares += autre.nbContentieuxDeclares;
        }

        /** Les taux se calculent une fois les sommes faites, jamais ligne a ligne. */
        public void figerTaux() {
            tauxPar30 = taux(encoursPar30, encours);
            tauxPar60 = taux(encoursPar60, encours);
            tauxPar90 = taux(encoursPar90, encours);
            tauxPar120 = taux(encoursPar120, encours);
            tauxPar180 = taux(encoursPar180, encours);
            tauxPar712 = taux(encoursPar712, encours);
            ventilation = tranchesEtendues ? ventiler() : null;
        }

        /**
         * Les tranches exclusives se deduisent des cumuls par difference : « a jour » = encours −
         * encours en retard, « 1 a 29 j » = encours en retard − PAR 30, « 30 a 89 j » = PAR 30 −
         * PAR 90, et ainsi de suite jusqu'a « 712 j et plus » = PAR 712. La somme se telescope et
         * redonne l'encours a la piece pres, quelle que soit la source (SAF en direct ou photo).
         */
        private List<TrancheDto> ventiler() {
            List<TrancheDto> v = new ArrayList<>();
            v.add(tranche(TRANCHE_A_JOUR, "À jour", null, null,
                    nbCredits - nbEnRetard, encours.subtract(nvl(encoursRetard))));
            for (int i = 0; i < DEBUTS_TRANCHES.length; i++) {
                int debut = DEBUTS_TRANCHES[i];
                Integer fin = finTranche(debut);
                long nb = nbCumule(debut) - (fin == null ? 0 : nbCumule(fin));
                BigDecimal enc = encoursCumule(debut).subtract(fin == null ? BigDecimal.ZERO : encoursCumule(fin));
                v.add(tranche(cleTranche(debut), libelleTranche(debut), debut, fin == null ? null : fin - 1, nb, enc));
            }
            return v;
        }

        /** Nombre de credits en retard de {@code jours} ou plus (1 = tous les retards). */
        private long nbCumule(int jours) {
            return switch (jours) {
                case 1 -> nbEnRetard;
                case 30 -> nbPar30;
                case 60 -> nbPar60;
                case 90 -> nbPar90;
                case 120 -> nbPar120;
                case 180 -> nbPar180;
                case 712 -> nbPar712;
                default -> throw new IllegalArgumentException("Borne sans cumul : " + jours);
            };
        }

        private BigDecimal encoursCumule(int jours) {
            return nvl(switch (jours) {
                case 1 -> encoursRetard;
                case 30 -> encoursPar30;
                case 60 -> encoursPar60;
                case 90 -> encoursPar90;
                case 120 -> encoursPar120;
                case 180 -> encoursPar180;
                case 712 -> encoursPar712;
                default -> throw new IllegalArgumentException("Borne sans cumul : " + jours);
            });
        }

        private TrancheDto tranche(String cle, String libelle, Integer debut, Integer fin, long nb, BigDecimal enc) {
            return TrancheDto.builder().cle(cle).libelle(libelle).debut(debut).fin(fin)
                    .nbCredits(nb).encours(enc).taux(taux(enc, encours)).build();
        }

        /** Portefeuille a jour : encours des credits sans aucune echeance impayee. */
        public BigDecimal getEncoursAJour() {
            return encours == null ? BigDecimal.ZERO : encours.subtract(nvl(encoursRetard));
        }

        public long getNbAJour() {
            return nbCredits - nbEnRetard;
        }

        public BigDecimal getTauxAJour() {
            return taux(getEncoursAJour(), encours);
        }

        public static BigDecimal taux(BigDecimal part, BigDecimal total) {
            if (total == null || total.signum() == 0 || part == null) {
                return BigDecimal.ZERO;
            }
            return part.multiply(BigDecimal.valueOf(100)).divide(total, 2, RoundingMode.HALF_UP);
        }

        private static BigDecimal nvl(BigDecimal v) {
            return v == null ? BigDecimal.ZERO : v;
        }
    }

    /** Reponse de l'ecran pour un point de service lu en direct (lot 1). */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PortefeuilleRisqueDto {
        private String codAgencia;
        private String desAgencia;
        private LocalDate dateLecture;
        private BigDecimal seuilPar30;      // en pourcentage
        private BigDecimal seuilPar90;
        private boolean estAgent;           // l'agent de credit ne voit que sa ligne et « Non affecte »
        private boolean peutParametrer;     // familles et seuils : Direction de l'exploitation, DG, SUPER_ADMIN
        private Long utilisateurId;
        private LigneRisqueDto total;
        private List<LigneRisqueDto> parProduit;
        private List<LigneRisqueDto> parFamille;
        /**
         * Le meme portefeuille a risque, groupe par filiere agricole. Vide quand SAF n'a pas
         * repondu sur ce point : l'ecran masque alors l'onglet plutot que d'afficher un tableau
         * vide sans explication.
         */
        private List<LigneRisqueDto> parFiliere;
        private List<LigneRisqueDto> parAgent;
        private List<LigneRisqueDto> croisement;
    }

    /** Reponse de l'ecran pour un perimetre (lot 2) : produit en direct, agents par la photo. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RisqueReseauDto {
        private String niveau;              // delegation, agence ou ps : le niveau des lignes de parNiveau
        private List<String> niveaux;       // niveaux consultables par le profil
        private Long agenceId;              // filtre de descente applique
        private String agence;
        private Long delegationId;
        private String delegation;
        private int nbPointsService;
        private LocalDate dateLecture;
        private LocalDate datePhoto;        // date de la photo qui alimente parAgent, null si aucune
        private boolean photoEnCours;
        /** Faux si la photo lue est anterieure a la V235 : PAR 180, PAR 712 et balance agee par agent indisponibles jusqu'a la prochaine. */
        private boolean photoTranchesEtendues;
        private BigDecimal seuilPar30;
        private BigDecimal seuilPar90;
        private boolean peutParametrer;
        private boolean peutPhotographier;  // relancer la photo : Direction de l'exploitation, SUPER_ADMIN
        private LigneRisqueDto total;
        private List<LigneRisqueDto> parNiveau;
        private List<LigneRisqueDto> parProduit;
        private List<LigneRisqueDto> parFamille;
        private List<LigneRisqueDto> parAgent;
    }

    /** Un credit derriere un chiffre de l'ecran, avec son gestionnaire designe. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreditRisqueDto {
        private PortefeuilleCreditDto credit;
        private Long agentUserId;
        private String agentNom;
        private boolean contentieuxDeclare;
    }

    /** Un type de credit SAF et la famille que la Direction de l'exploitation lui a donnee. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FamilleProduitDto {
        private Long tipCredito;
        private String libelleSaf;
        private String famille;
        private String libelleCourt;
        private BigDecimal seuilPar30;
        private BigDecimal seuilPar90;
        private long nbCredits;             // sur le reseau, au moment de la lecture
        private BigDecimal encours;
        private String modifiePar;
        private java.time.OffsetDateTime modifieLe;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FamilleRequest {
        @NotNull private Long tipCredito;
        private String libelleSaf;
        private String famille;
        private String libelleCourt;
        private BigDecimal seuilPar30;
        private BigDecimal seuilPar90;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeuilsRequest {
        @NotNull private BigDecimal seuilPar30;
        @NotNull private BigDecimal seuilPar90;
    }
}
