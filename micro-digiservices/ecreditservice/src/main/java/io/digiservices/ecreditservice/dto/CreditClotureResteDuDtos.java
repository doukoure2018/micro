package io.digiservices.ecreditservice.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * La page « Crédits clôturés avec reste dû » (V240). Jumelle de {@link CompteMalAdosseDtos} :
 * les compteurs portent toujours sur la TOTALITE du stock ouvert, la liste sur ce que le filtre
 * retient.
 */
public final class CreditClotureResteDuDtos {

    private CreditClotureResteDuDtos() {
    }

    /** Une anomalie, telle que l'ecran et le classeur la lisent. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class LigneDto {
        private Long id;
        private String codAgencia;
        private String desAgencia;
        private Long numCredito;
        private String codCliente;
        private String nomCliente;
        private Integer tipCredito;
        private BigDecimal monCredito;
        private LocalDate fecApertura;
        private LocalDate fecVencimiento;
        /** La date ou SAF a cloture le credit. */
        private LocalDate fecCancelacion;
        private String idCuenta;

        private Integer nbEcheances;
        private BigDecimal resteCapital;
        private BigDecimal resteInterets;
        private BigDecimal resteAutres;
        private BigDecimal resteTotal;
        private BigDecimal capitalPaye;
        private Integer nbPaiements;

        private Integer typeDerniereOp;
        /** Le code ecrit en clair quand son sens est etabli, « Code N » sinon. */
        private String libelleDerniereOp;
        private LocalDate dateDerniereOp;
        private BigDecimal montantDerniereOp;
        private String agenceDerniereOp;
        private BigDecimal prelevementDu;
        private BigDecimal prelevementPaye;
        private Long creditSuivant;
        private BigDecimal soldeCompteRemb;

        private String famille;
        private String familleLibelle;
        private boolean prelevementPartiel;
        private boolean recuperableSurCompte;

        private String saisiPar;
        private String nomSaisiPar;
        private LocalDateTime dateSaisie;
        private String agentCredit;
        private String nomAgentCredit;

        private OffsetDateTime detecteAt;
        private OffsetDateTime dernierVuAt;
        private OffsetDateTime familleChangeeAt;
        private OffsetDateTime signaleAt;
        private OffsetDateTime corrigeAt;
        /** CORRIGE ou HORS_PERIMETRE, quand la ligne est close. */
        private String fermetureMotif;
        private BigDecimal resteALaCorrection;
        private String familleALaCorrection;
        /** Derniere confrontation a SAF demandee depuis l'ecran, et ce qu'elle a conclu. */
        private OffsetDateTime verifieSafAt;
        private String verificationConclusion;
        private String verificationLibelle;

        /** Suivi : digi ne regularise pas SAF, il note qui s'en occupe. */
        private String traitePar;
        private OffsetDateTime traiteAt;
        private String commentaire;
        private Long joursDepuisPriseEnCharge;
        /**
         * Vrai quand la ligne releve du courriel (famille alertee, seuil des interets). Nomme
         * {@code estATraiter} et non {@code aTraiter} : Lombok genere {@code isATraiter()}, que
         * Jackson publie sous le nom « atraiter », et l'ecran lirait un champ toujours absent.
         */
        private boolean estATraiter;

        // ------------------------------------------------------------ volet SANS_ECHEANCIER (V244)
        /** CLOTURE, SANS_ECHEANCIER ou CAPITAL_NON_ENCAISSE. */
        private String volet;
        private String indEstado;
        /** Le solde que SAF affiche pour le credit. */
        private BigDecimal monSaldo;
        /** Les lignes presentes dans le plan, a comparer aux echeances prevues. */
        private Integer nbLignesPlan;
        private Integer nbEcheancesPrevues;
        /** Le capital que les echeances ouvertes appellent encore. */
        private BigDecimal capitalOuvert;
        private LocalDate derniereEcheance;
        private LocalDate derniereFermeture;

        // ------------------------------------------------------------ volet CAPITAL_NON_ENCAISSE (V245)
        /** Le montant decaisse. */
        private BigDecimal monDecaisse;
        /** Le capital des mouvements de paiement ; {@code capitalPaye} porte celui des recus. */
        private BigDecimal capitalMouvements;
        private LocalDate dernierRecu;
        private Integer typeDernierRecu;
        /** Le code du dernier recu ecrit en clair. */
        private String libelleDernierRecu;
        /** Le capital reste inscrit sur des echeances fermees. */
        private BigDecimal capitalPlanFerme;
    }

    /** Un regroupement et ce qu'il pese. Sert aux trois synthèses de l'ecran. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CompteurDto {
        private String cle;
        private String libelle;
        private long nb;
        private long nbATraiter;
        /** Parmi eux, ceux dont le compte de remboursement couvre le reste du. */
        private long nbRecuperables;
        private BigDecimal resteTotal;
        private BigDecimal resteCapital;
        /** Volet SANS_ECHEANCIER : le solde SAF cumule des credits du regroupement. */
        private BigDecimal soldeSaf;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class SituationDto {
        /** Le volet que cette situation decrit : CLOTURE, SANS_ECHEANCIER ou CAPITAL_NON_ENCAISSE. */
        private String volet;
        /** Volet SANS_ECHEANCIER : le solde SAF cumule des credits ouverts au journal. */
        private BigDecimal soldeSafOuvert;
        /** Anomalies encore ouvertes, toutes familles confondues. */
        private long nbOuvertes;
        private BigDecimal resteTotalOuvert;
        private BigDecimal resteCapitalOuvert;
        /** Celles qui relevent du courriel. */
        private long nbATraiter;
        /** Celles dont le compte de remboursement couvre le reste du : regularisables tout de suite. */
        private long nbRecuperables;
        private long nbPrisesEnCharge;
        /** Prises en charge depuis plus de sept jours et toujours en anomalie. */
        private long nbPrisesEnChargeAnciennes;
        private long nbCorrigeesCeMois;
        private long nbDetecteesAujourdhui;

        @Builder.Default
        private List<CompteurDto> parFamille = new ArrayList<>();
        @Builder.Default
        private List<CompteurDto> parAgence = new ArrayList<>();
        @Builder.Default
        private List<CompteurDto> parUsager = new ArrayList<>();
        @Builder.Default
        private List<LigneDto> lignes = new ArrayList<>();

        private long nbLignesFiltrees;
        private boolean tronquee;
        private OffsetDateTime dernierPassage;
        /** La date de depart de la surveillance et les seuils, pour que l'ecran les dise. */
        private LocalDate dateDebut;
        /** Volet CAPITAL_NON_ENCAISSE : seuls les credits ouverts depuis cette date sont lus. */
        private LocalDate ouvertureDebut;
        private BigDecimal seuilReste;
        private BigDecimal seuilAlerteInterets;
        private String message;
    }
}
