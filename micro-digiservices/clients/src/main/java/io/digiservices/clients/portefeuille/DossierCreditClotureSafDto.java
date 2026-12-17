package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Le dossier d'un credit cloture avec reste du, tel que SAF le montre a l'instant.
 *
 * <p>Il repond aux questions de la regularisation : qu'est-ce qui reste du, echeance par
 * echeance ; qu'est-ce qui a ete paye ; comment le credit a-t-il ete cloture (derniere
 * operation, prelevement automatique) ; et l'argent est-il encore sur le compte.</p>
 *
 * <p>Le credit est lu quel que soit son etat : un credit rouvert depuis la detection doit se
 * voir comme tel. Les montants agreges sont calcules comme dans la liste, ce qui permet de
 * rejouer {@link CreditClotureResteDuRegle} sur ce seul dossier.</p>
 *
 * <p>Lu dans la base de PRODUCTION.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DossierCreditClotureSafDto {

    /** Une echeance encore ouverte (etat A) du plan de paiement. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EcheanceDto {
        private Integer numCuota;
        private LocalDate fecCuota;
        private BigDecimal salPrincipal;
        private BigDecimal salInt;
        private BigDecimal salComision;
        private BigDecimal salPoliza;
        private String indEstado;
    }

    /**
     * Un recu du credit. Les colonnes de {@code PR_RECIBOS} autres que {@code MON_PRINCIPAL} et
     * {@code TIP_TRANSACCION} n'ont pas ete confirmees sur SAF : elles sont lues si elles
     * existent, sous plusieurs noms possibles, et laissees vides sinon.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RecuDto {
        private String numero;
        private LocalDate date;
        private Integer tipTransaccion;
        private String libelleOperation;
        private BigDecimal monPrincipal;
        private BigDecimal monInteres;
        private BigDecimal monTotal;
        private String indEstado;
    }

    // Le credit, tel que SAF le porte maintenant
    private String codAgencia;
    private String desAgencia;
    private Long numCredito;
    private String codCliente;
    private String nomCliente;
    private BigDecimal monCredito;
    private BigDecimal monSaldo;
    private String indEstado;
    private LocalDate fecApertura;
    private LocalDate fecVencimiento;
    private LocalDate fecCancelacion;
    private String idCuenta;
    private String codUsuario;
    private String nomUsuario;
    private String codOficial;
    private String nomOficial;

    // Les memes agregats que la liste
    private Integer nbEcheances;
    private BigDecimal resteCapital;
    private BigDecimal resteInterets;
    private BigDecimal resteAutres;
    private BigDecimal resteTotal;
    private BigDecimal capitalPaye;
    private Integer nbPaiements;
    private Long creditSuivant;

    // La derniere operation
    private Integer typeDerniereOp;
    private String libelleDerniereOp;
    private LocalDate dateDerniereOp;
    private BigDecimal montantDerniereOp;
    private String agenceDerniereOp;

    // La derniere ligne de prelevement automatique ; absente si le credit n'en a pas
    private boolean prelevementExiste;
    private LocalDate prelevementDate;
    private BigDecimal prelevementDu;
    private BigDecimal prelevementPaye;

    /** Le solde disponible du compte de remboursement a l'instant ; null si le compte n'existe pas. */
    private BigDecimal soldeCompteRemb;
    private String etatCompteRemb;

    @Builder.Default
    private List<EcheanceDto> echeancesOuvertes = new ArrayList<>();
    @Builder.Default
    private List<RecuDto> recus = new ArrayList<>();

    /**
     * Le nombre REEL de recus du credit dans SAF. La liste {@code recus} est bornee aux plus
     * recents : c'est ce compteur, pas sa taille, qui dit si un paiement est arrive depuis.
     */
    private Integer nbRecusTotal;
}
