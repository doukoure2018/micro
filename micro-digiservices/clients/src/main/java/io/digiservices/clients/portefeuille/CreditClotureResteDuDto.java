package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Credit que SAF2000 a cloture (etat C, solde nul) alors que son plan de paiement garde un
 * reste du (DSIG, 15/12/2026).
 *
 * <p>SAF cloture le credit lors d'un paiement qui ne couvre pas la somme due, que ce soit par
 * le prelevement automatique ({@code PR_BIT_PAGO_MASIVO}) ou par un paiement ordinaire. Le
 * credit sort alors du portefeuille et du PAR, mais ses echeances restent ouvertes : l'argent
 * n'a jamais ete encaisse. Juste apres la cloture, il est souvent encore sur le compte de
 * remboursement, d'ou l'interet d'une detection rapide.</p>
 *
 * <p>Le reste du est la somme, sur les SEULES echeances a l'etat {@code A}, de
 * {@code SAL_PRINCIPAL}, {@code SAL_INT}, {@code SAL_COMISION} et {@code SAL_POLIZA}. Sur une
 * echeance a l'etat {@code C}, ces colonnes reprennent les montants d'origine : les additionner
 * compterait comme du une echeance payee.</p>
 *
 * <p>La famille et les deux indicateurs sont calcules par {@link CreditClotureResteDuRegle},
 * la meme regle que la verification a l'unite rejoue cote ecreditservice.</p>
 *
 * <p>Lu dans la base de PRODUCTION.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreditClotureResteDuDto {

    // Les cinq familles, dans l'ordre de priorite : un credit n'en porte qu'une.
    public static final String REFINANCEMENT_PROBABLE = "REFINANCEMENT_PROBABLE";
    public static final String CLOTURE_SANS_PAIEMENT = "CLOTURE_SANS_PAIEMENT";
    public static final String CAPITAL_NON_REMBOURSE = "CAPITAL_NON_REMBOURSE";
    public static final String INTERETS_NON_ENCAISSES = "INTERETS_NON_ENCAISSES";
    public static final String PLAN_NON_MIS_A_JOUR = "PLAN_NON_MIS_A_JOUR";

    // Les deux volets du meme journal (V244). Un credit n'appartient qu'a un seul : le premier
    // porte sur des credits clos (etat C), le second sur des credits vivants (etat D).
    /** Credit clos par SAF, solde nul, alors que son plan garde des echeances ouvertes (V240). */
    public static final String VOLET_CLOTURE = "CLOTURE";
    /** Credit vivant qui porte un solde alors que son plan n'a plus rien a appeler (V244). */
    public static final String VOLET_SANS_ECHEANCIER = "SANS_ECHEANCIER";
    /**
     * Credit clos, plan entierement ferme, dont le capital decaisse depasse ce que les recus ET
     * les mouvements montrent encaisse (V245).
     */
    public static final String VOLET_CAPITAL_NON_ENCAISSE = "CAPITAL_NON_ENCAISSE";

    // Les familles du volet CAPITAL_NON_ENCAISSE, dans l'ordre de priorite, apres
    // REFINANCEMENT_PROBABLE qu'il partage avec le premier volet (voir CreditCapitalNonEncaisseRegle).
    /** Le dernier recu est une operation de cloture anticipee (type 40) : une echeance au moins n'a pas ete encaissee. */
    public static final String ECHEANCE_NON_ENCAISSEE = "ECHEANCE_NON_ENCAISSEE";
    /** Le credit a ete clos plus de trente jours apres son dernier recu, ou sans aucun recu. */
    public static final String CLOS_SANS_PAIEMENT = "CLOS_SANS_PAIEMENT";
    /** Clos par un paiement ordinaire, plan solde, alors que le capital n'est pas encaisse en totalite. */
    public static final String PLAN_SOLDE_CAPITAL_DU = "PLAN_SOLDE_CAPITAL_DU";

    // Les cinq familles du volet SANS_ECHEANCIER, dans l'ordre de priorite
    // (voir CreditSansEcheancierRegle).
    /** Les recus couvrent tout le capital octroye, mais SAF garde un solde et ne clot pas le credit. */
    public static final String PAYE_NON_SOLDE = "PAYE_NON_SOLDE";
    /** Plus aucune echeance ouverte, et le plan a moins de lignes que le nombre d'echeances prevu. */
    public static final String PLAN_AMPUTE = "PLAN_AMPUTE";
    /** Toutes les echeances prevues existent et sont fermees, alors que du capital reste du. */
    public static final String ECHEANCES_FERMEES = "ECHEANCES_FERMEES";
    /** Des echeances restent ouvertes mais ne portent plus rien, alors que du capital reste du. */
    public static final String ECHEANCES_A_ZERO = "ECHEANCES_A_ZERO";
    /** Plan incomplet dont la derniere ligne est deja echue : une partie du solde n'a pas d'echeance. */
    public static final String PLAN_EPUISE = "PLAN_EPUISE";

    // Le credit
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
    /** Le compte de remboursement ({@code PR_CREDITOS.ID_CUENTA}). */
    private String idCuenta;

    // Ce que le plan garde ouvert (echeances a l'etat A, hors echeance 0)
    private Integer nbEcheances;
    private BigDecimal resteCapital;
    private BigDecimal resteInterets;
    /** Commissions et assurance restantes. */
    private BigDecimal resteAutres;
    /** Capital + interets + autres. */
    private BigDecimal resteTotal;

    // Ce qui a ete reellement paye (recus hors decaissement)
    private BigDecimal capitalPaye;
    private Integer nbPaiements;

    // La derniere operation sur le credit, hors frais (1) et approbation (31)
    /** Code brut : 3 decaissement, 4 paiement, 40 remboursement total ; 9 et 11 non interpretes. */
    private Integer typeDerniereOp;
    private LocalDate dateDerniereOp;
    private BigDecimal montantDerniereOp;
    private String agenceDerniereOp;

    // La derniere ligne du prelevement automatique, s'il y en a une
    private BigDecimal prelevementDu;
    private BigDecimal prelevementPaye;

    /** Un autre credit du meme client ouvert a 15 jours de la cloture : refinancement probable. */
    private Long creditSuivant;
    /** Le solde disponible du compte de remboursement a l'instant. */
    private BigDecimal soldeCompteRemb;

    // Qui a saisi le credit, et qui le porte
    private String saisiPar;
    private String nomSaisiPar;
    private LocalDateTime dateSaisie;
    private String agentCredit;
    private String nomAgentCredit;

    // Calcule par CreditClotureResteDuRegle
    /** L'une des cinq constantes ci-dessus. */
    private String famille;
    /** Le dernier prelevement automatique a preleve moins que ce qui etait du. */
    private boolean prelevementPartiel;
    /** Le compte de remboursement couvre le reste du : la regularisation est possible tout de suite. */
    private boolean recuperableSurCompte;

    // ---------------------------------------------------------------- volet SANS_ECHEANCIER (V244)
    /** {@link #VOLET_CLOTURE} ou {@link #VOLET_SANS_ECHEANCIER} ; absent = CLOTURE (lignes d'avant V244). */
    private String volet;
    /** L'etat du credit dans SAF ({@code PR_CREDITOS.IND_ESTADO}) : D pour un credit vivant. */
    private String indEstado;
    /** Le solde que SAF affiche pour le credit ({@code MON_SALDO}). */
    private BigDecimal monSaldo;
    /** Le nombre de lignes presentes dans le plan, hors echeance 0, quel que soit leur etat. */
    private Integer nbLignesPlan;
    /** Le nombre d'echeances prevu a l'octroi ({@code PR_CREDITOS.CANT_CUOTAS}). */
    private Integer nbEcheancesPrevues;
    /** Le capital encore porte par les echeances ouvertes du plan. */
    private BigDecimal capitalOuvert;
    /** La date de la derniere ligne du plan, ouverte ou non. */
    private LocalDate derniereEcheance;
    /** La date ou la derniere echeance a ete fermee : c'est le moment ou l'anomalie est nee. */
    private LocalDate derniereFermeture;

    // ---------------------------------------------------------------- volet CAPITAL_NON_ENCAISSE (V245)
    /** Le montant decaisse ({@code PR_CREDITOS.MON_DESEMBOLSADO}). */
    private BigDecimal monDecaisse;
    /**
     * Le capital des mouvements de paiement du credit dans son agence ({@code PR_MOVIMIENTOS},
     * types 4, 7, 11 et 40). {@link #capitalPaye} porte celui des recus ({@code PR_RECIBOS}) :
     * aucun des deux temoins n'est complet, le capital encaisse est le plus grand des deux.
     */
    private BigDecimal capitalMouvements;
    /** La date du dernier recu de paiement du credit dans son agence. */
    private LocalDate dernierRecu;
    /** Le type du dernier recu : 40 = operation de cloture anticipee. */
    private Integer typeDernierRecu;
    /** Le capital reste inscrit ({@code SAL_PRINCIPAL}) sur des echeances fermees. Indicatif. */
    private BigDecimal capitalPlanFerme;
}
