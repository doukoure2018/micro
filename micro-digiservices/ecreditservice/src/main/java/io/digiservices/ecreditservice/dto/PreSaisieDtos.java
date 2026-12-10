package io.digiservices.ecreditservice.dto;

import io.digiservices.clients.portefeuille.CreditSyntheseMembreDto;
import io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Le dossier de pre-saisie d'une demande de credit : tout ce que digi et SAF savent d'un
 * membre au moment ou l'agent tape son numero, en un seul aller-retour.
 *
 * <p>Chaque bloc porte son etat, sa source et la date de sa donnee : un bloc que SAF n'a
 * pas pu rendre est INDISPONIBLE, jamais vide en silence, et l'agent voit si ce qu'il lit
 * date de l'instant (production) ou de la veille (sauvegarde).</p>
 */
public final class PreSaisieDtos {

    private PreSaisieDtos() {
    }

    public static final String OK = "OK";
    public static final String INDISPONIBLE = "INDISPONIBLE";
    public static final String ABSENT = "ABSENT";

    public static final String PRODUCTION = "PRODUCTION";
    public static final String SAUVEGARDE = "SAUVEGARDE";
    public static final String DIGI = "DIGI";

    /** Source du statut et du rang : calcules depuis SAF, ou laisses a l'agent faute de SAF. */
    public static final String SOURCE_SAF = "SAF";
    public static final String SOURCE_SAISIE = "SAISIE";

    public static final String NOUVEAU = "Nouveau";
    public static final String RENOUVELLEMENT = "Renouvellement";

    /** Age au-dela duquel une demande de reference n'est plus assez sure pour figer des champs. */
    public static final int AGE_MAX_MOIS_POUR_FIGER = 24;

    /** Ecrans du journal audit_consultation (V195) poses par la pre-saisie. */
    public static final String ECRAN_PRE_SAISIE = "PRE_SAISIE";
    public static final String ECRAN_IDENTITE_DEVERROUILLEE = "IDENTITE_DEVERROUILLEE";

    @Data
    @Builder
    public static class Bloc<T> {
        private String etat;
        private String source;
        private LocalDateTime dateDonnee;
        private String message;
        private T donnees;

        public static <T> Bloc<T> ok(String source, LocalDateTime dateDonnee, T donnees) {
            return Bloc.<T>builder().etat(OK).source(source).dateDonnee(dateDonnee).donnees(donnees).build();
        }

        public static <T> Bloc<T> absent(String source, String message) {
            return Bloc.<T>builder().etat(ABSENT).source(source).message(message).build();
        }

        public static <T> Bloc<T> indisponible(String source, String message) {
            return Bloc.<T>builder().etat(INDISPONIBLE).source(source).message(message).build();
        }

        public boolean estOk() {
            return OK.equals(etat);
        }
    }

    /** Le verdict Nouveau / Renouvellement, calcule par le serveur depuis les credits SAF. */
    @Data
    @Builder
    public static class Profil {
        private String statutCredit;
        private Integer rangCredit;
        private int nbCreditsSoldes;
        private int nbCreditsEnCours;
        private int nbCreditsExclus;
        /** Credit encore ouvert (solde positif, contentieux ou apure) ; null si aucun. */
        private CreditSyntheseMembreDto creditEnCours;
        /** Le dernier credit solde, rappele a cote des caracteristiques du nouveau pret. */
        private CreditSyntheseMembreDto dernierCreditSolde;
        /** L'etat du credit en cours a ete relu en production (vrai) ou vient de la copie de la veille (faux). */
        private boolean creditEnCoursConfirmeProduction;
        private String message;
    }

    /** La demande digi dont les champs stables sont repris. */
    @Data
    @Builder
    public static class Reference {
        private DemandeIndividuel demande;
        /** Vrai quand la demande est allee jusqu'a VALIDATED_FINAL. */
        private boolean validee;
        private long ageMois;
        /** Validee et recente : l'identite peut etre figee. Sinon tout est seulement propose. */
        private boolean figeable;
        private List<GarantiePropose> garanties;
    }

    /** Resultat de l'anti-doublon, meme contenu que GET /ecredit/demande-en-cours. */
    @Data
    @Builder
    public static class Doublon {
        private boolean enCours;
        private boolean bloquante;
        private int joursRefus;
        private Long ageJours;
        private Long demandeIndividuelId;
        private String nom;
        private String prenom;
        private BigDecimal montantDemande;
        private String validationState;
        private LocalDateTime createdAt;
    }

    @Data
    @Builder
    public static class Dossier {
        private String numeroMembre;
        private VerificationMembreDto membre;
        private Bloc<Profil> profil;
        private Bloc<SyntheseCreditsMembreDto> credits;
        private Bloc<Reference> reference;
        private Bloc<Doublon> doublon;
        /** Fiche signaletique SAF (production), telle que la rend ebanking : codes + libelles calcules. */
        private Bloc<Map<String, Object>> fiche;
        /** Comptes et soldes (production + middleware) ; ABSENT quand le compte n'y a pas droit. */
        private Bloc<Map<String, Object>> comptes;
        /** Le demandeur a-t-il droit aux soldes et aux operations ? */
        private boolean soldesAutorises;
        /** L'agence SAF du membre est-elle dans le perimetre du demandeur ? Hors perimetre : credits et comptes retenus. */
        private boolean dansPerimetre;
        private LocalDateTime genereLe;
    }

    /** Un champ dont la valeur a change entre le dossier d'origine et la nouvelle demande. */
    @Data
    @Builder
    public static class ChampModifie {
        private String champ;
        private String libelle;
        private Object avant;
        private Object apres;
        /** Origine declaree a la saisie : DOSSIER, SAF, SAISIE ; null si le champ n'a pas ete pre-rempli. */
        private String origine;
    }

    /** Ce que le DA lit sur un dossier de renouvellement : d'ou il vient et ce qui a change. */
    @Data
    @Builder
    public static class Renouvellement {
        private Long demandeIndividuelId;
        private String statutCredit;
        private Integer rangCredit;
        private String statutCreditSource;
        private DemandeIndividuel origine;
        private List<ChampModifie> champsModifies;
        private int nbChampsRepris;
        private Map<String, String> originePrefill;
        private Map<String, Object> creditSafEnCours;
        private Map<String, Object> scoreConfianceSaisie;
        private String identiteDeverrouilleeMotif;
    }
}
