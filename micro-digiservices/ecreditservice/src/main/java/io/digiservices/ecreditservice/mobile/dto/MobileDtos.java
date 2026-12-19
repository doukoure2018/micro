package io.digiservices.ecreditservice.mobile.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Ce que l'application mobile envoie et reçoit. Des records : ces objets ne portent aucune
 * règle, seulement la forme de l'échange.
 */
public final class MobileDtos {

    private MobileDtos() {
    }

    /**
     * Un téléphone qui se déclare.
     *
     * <p>Dans le CORPS de la requête, et non dans l'adresse. Un jeton Expo s'écrit
     * {@code ExponentPushToken[xxx]} : les crochets sont interdits dans une cible de requête
     * (RFC 3986) et Tomcat rejetait l'appel avant même d'atteindre l'application — « Invalid
     * character found in the request target », 17/11/2026. Même encodé, un jeton n'a rien à
     * faire dans une URL : il se retrouverait dans chaque journal d'accès et chaque mandataire
     * traversé.</p>
     */
    public record AppareilDeclare(String jeton, String plateforme, String modele, String version) {
    }

    /** Une saisie telle qu'elle arrive du téléphone, avec l'identifiant créé là-bas. */
    public record VisiteRecue(
            String identifiantClient,
            String codAgencia,
            Long numCredito,
            String codCliente,
            OffsetDateTime saisieAt,
            String typeContact,
            String resultat,
            String motifRetard,
            BigDecimal promesseMontant,
            LocalDate promesseDate,
            String appreciation,
            String remarque,
            BigDecimal latitude,
            BigDecimal longitude,
            Integer precisionM,
            String corrigeIdentifiantClient) {
    }

    /**
     * Un lot de saisies, tel qu'un téléphone le transmet.
     *
     * <p>{@code origine} dit si l'envoi est parti TOUT SEUL, pendant que l'agent faisait autre
     * chose ({@code FOND}), ou parce qu'il regardait l'écran ({@code ECRAN}). Seul le premier
     * mérite une notification : annoncer « 3 saisies transmises » à quelqu'un qui vient
     * d'appuyer sur « Synchroniser » est du bruit.</p>
     */
    public record LotRecu(String jetonAppareil, String origine, List<VisiteRecue> visites) {

        public static final String FOND = "FOND";

        public boolean partiToutSeul() {
            return FOND.equalsIgnoreCase(origine);
        }
    }

    /**
     * Le sort d'UNE saisie. Le téléphone s'en sert pour vider sa file : ACCEPTEE et DOUBLON
     * se rangent, REFUSEE revient à l'agent avec son motif.
     */
    public record SortSaisie(String identifiantClient, String sort, String motif, Long id) {

        public static final String ACCEPTEE = "ACCEPTEE";
        public static final String DOUBLON = "DOUBLON";
        public static final String REFUSEE = "REFUSEE";

        public static SortSaisie acceptee(String identifiant, Long id) {
            return new SortSaisie(identifiant, ACCEPTEE, null, id);
        }

        public static SortSaisie doublon(String identifiant, Long id) {
            return new SortSaisie(identifiant, DOUBLON, "Saisie deja recue", id);
        }

        public static SortSaisie refusee(String identifiant, String motif) {
            return new SortSaisie(identifiant, REFUSEE, motif, null);
        }
    }

    /** Le compte rendu d'un lot, qui alimente la notification « 3 saisies transmises ». */
    public record LotTraite(Long lotId, int recues, int acceptees, int refusees, int doublons,
                            List<SortSaisie> sorts) {
    }

    /**
     * Une ligne du portefeuille de l'agent, telle que le téléphone l'affiche hors ligne.
     *
     * <p>{@code montantsAt} date les chiffres : SAF à l'instant, ou la dernière lecture SAF
     * réussie quand le VPN bancaire est coupé. Vide, il dit que les montants sont inconnus —
     * l'écran montre alors le crédit et son membre, pas un zéro qui mentirait.</p>
     *
     * <p>{@code horsCreditsVivants} sépare deux silences que l'agent ne doit pas confondre. SAF a
     * répondu pour ce point de service sans porter ce crédit parmi les vivants : il est
     * remboursé (capital restant dû nul) ou clos — l'affectation est à fermer, ce n'est pas une
     * panne. Ou SAF n'a rien dit du tout, et les chiffres reviendront.</p>
     *
     * <p>Le mot compte : le crédit EXISTE dans SAF. La lecture du portefeuille exclut
     * {@code IND_ESTADO IN ('C','T','X')} et {@code MON_SALDO = 0}, et c'est tout ce que son
     * absence de la réponse prouve.</p>
     */
    public record CreditPortefeuille(
            String codAgencia,
            Long numCredito,
            String codCliente,
            String nomClient,
            String telephone,
            /** Les trois que SAF ne porte pas : ils viennent du dossier de credit dans digi. */
            String telephoneAutre,
            String adresseDomicile,
            String lieuActivite,
            String produit,
            BigDecimal encours,
            BigDecimal montantImpaye,
            Integer joursRetard,
            LocalDate prochaineEcheance,
            BigDecimal prochaineEcheanceMontant,
            String derniereAppreciation,
            OffsetDateTime derniereVisiteAt,
            LocalDate promesseDate,
            BigDecimal promesseMontant,
            OffsetDateTime montantsAt,
            boolean horsCreditsVivants) {
    }

    /**
     * Ce que le téléphone ne peut pas calculer seul : le portefeuille une semaine plus tôt, et le
     * sociétariat. Le portefeuille du jour se calcule sur le téléphone, à partir de sa copie.
     * Chaque bloc peut être nul : sa source n'a pas répondu, et l'écran le dit.
     */
    public record Indicateurs(SemainePrecedente semainePrecedente, Societariat societariat,
                              OffsetDateTime calculesLe) {
    }

    /** La photo de 08h40 d'il y a sept jours, sommée sur les points de service et les types. */
    public record SemainePrecedente(LocalDate date, int nbCredits, BigDecimal encours, int nbEnRetard,
                                    /** Nul pour une photo d'avant la V235 : PAJ alors inconnu. */
                                    BigDecimal encoursRetard,
                                    BigDecimal encoursPar30, int nbPar30,
                                    BigDecimal encoursPar90, int nbPar90) {
    }

    public record Societariat(CorrectionsDuPointDeService corrections, MembresDuPortefeuille membres) {
    }

    /** Les fiches des lots ouverts du point de service de l'agent (V230), état lu à l'instant. */
    public record CorrectionsDuPointDeService(String codePs, LocalDate importeLe, Integer jours,
                                              int total, int terminees, int aCorriger, int aValider,
                                              int rejetees, int valideesSemaine,
                                              List<FicheAReprendre> aReprendre) {
    }

    public record FicheAReprendre(String codCliente, String nom, String etat, String anomalies,
                                  boolean saisieParMoi) {
    }

    /** Les membres des crédits affectés, par dernière classe de confiance (A–E, N = non noté). */
    public record MembresDuPortefeuille(int nombre, Map<String, Integer> parClasse, int degrades) {
    }

    /** Le profil que l'application affiche en tête, et garde hors ligne. */
    public record Profil(Long userId, String nom, String role, String codAgencia,
                         String pointVente, String agence, String delegation,
                         Integer note, String classe) {
    }

    /**
     * Ce que le directeur d'agence voit de son équipe. Il LIT : aucune décision ne passe par
     * le téléphone, elles restent sur le poste de travail.
     *
     * <p>Les agents silencieux sont donnés à part, et non déduits à l'écran : c'est la première
     * chose qu'un directeur doit voir, et le seuil de silence appartient au serveur.</p>
     */
    public record EquipeVue(int joursObserves, int joursSilence,
                            List<AgentVu> agents, List<AgentVu> silencieux,
                            List<VisiteEnregistree> visites) {
    }

    /** Un agent de l'équipe, et ce que ses visites disent de lui. */
    public record AgentVu(Long userId, String nom, String codAgencia, String pointVente,
                          int nbCredits, int nbVisites, OffsetDateTime derniereVisiteAt,
                          int nbA, int nbB, int nbC, int nbD) {
    }

    /** Une entrée de liste fermée, servie par différence depuis la dernière synchronisation. */
    public record EntreeReferentiel(String liste, String code, String libelle, int ordre,
                                    boolean actif) {
    }

    /**
     * Le détail d'un crédit : son échéancier SAF, les cautions que digi connaît, et le dernier
     * endroit où l'agent a trouvé le membre.
     *
     * <p>Un seul aller-retour : sur un forfait de terrain, trois appels pour une fiche sont
     * trois fois le risque de n'en voir aucun aboutir.</p>
     */
    public record FicheCredit(List<EcheanceVue> echeancier,
                              List<DossierCautions> cautions,
                              PositionVue dernierePosition,
                              boolean echeancierIncomplet) {
    }

    /** Une ligne d'échéancier, telle que SAF la porte. */
    public record EcheanceVue(Long numero, LocalDate date, BigDecimal montant,
                              BigDecimal capitalRestant, BigDecimal interetsRestants,
                              LocalDate payeeLe) {

        public boolean payee() {
            return payeeLe != null;
        }
    }

    /**
     * Les cautions d'UN dossier digi du membre.
     *
     * <p>Les cautions sont attachées à un dossier, pas à un crédit SAF : rien dans la base ne
     * dit lequel des dossiers d'un membre a donné ce crédit-là. Plutôt que de deviner, on rend
     * les dossiers du membre avec leur date et leur montant — l'agent reconnaît le sien.</p>
     */
    public record DossierCautions(Long demandeindividuelId, LocalDate deposeLe,
                                  BigDecimal montantDemande, String etat,
                                  List<Caution> personnes,
                                  List<GarantieVue> garanties) {
    }

    /** Une garantie proposée dans le dossier : « Caution Solidaire · BULLETIN DE SOLDE · 2 186 670 ». */
    public record GarantieVue(String type, String description, BigDecimal valeur) {
    }

    public record Caution(String nom, String prenom, String telephone, String profession,
                          String adresse) {
    }

    /** Le dernier endroit où une visite a situé ce crédit. */
    public record PositionVue(BigDecimal latitude, BigDecimal longitude, Integer precisionM,
                              OffsetDateTime saisieAt, String agent) {
    }

    /** Une visite déjà enregistrée, telle que la fiche du crédit la montre. */
    public record VisiteEnregistree(Long id, String codAgencia, Long numCredito,
                                    OffsetDateTime saisieAt, String typeContact, String resultat,
                                    String motifRetard, BigDecimal promesseMontant,
                                    LocalDate promesseDate, String appreciation, String remarque,
                                    String agent, boolean horsPortefeuille, int nbPhotos) {
    }
}
