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
}
