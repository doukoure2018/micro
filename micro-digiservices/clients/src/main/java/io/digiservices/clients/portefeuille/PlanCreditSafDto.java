package io.digiservices.clients.portefeuille;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Un credit de SAF avec son plan de paiement entier et ses remboursements, tel que la
 * reconstitution du plan en a besoin (DSIG, 01/01/2027). Lu dans la base de PRODUCTION, sans
 * rien ecrire.
 *
 * <p>Les lignes de {@code PR.PR_PLAN_PAGOS} sont rendues colonne par colonne, dans l'ordre de la
 * table, chaque valeur sous forme de texte : un nombre en ecriture decimale simple, une date au
 * format ISO, un texte tel quel (espaces compris, SAF met un espace dans NUM_RECIBO). Le type de
 * chaque colonne est dans {@link #typesColonnes} : {@code N} nombre, {@code D} date, {@code T}
 * texte. Ainsi aucune colonne n'est perdue ni arrondie en route, meme celles que digi ne
 * calcule pas.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PlanCreditSafDto {

    public static final String TYPE_NOMBRE = "N";
    public static final String TYPE_DATE = "D";
    public static final String TYPE_TEXTE = "T";

    /** Les transactions de remboursement retenues par le script V3.6 de la DSIG. */
    public static final List<Integer> TRANSACTIONS_REMBOURSEMENT = List.of(4, 40, 5, 7, 81);

    /** Un remboursement lu dans PR.PR_MOVIMIENTOS. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Mouvement {
        private Long numMovimiento;
        private LocalDateTime fecMovimiento;
        private Integer tipTransaccion;
        private BigDecimal monPrincipal;
        private BigDecimal monInt;
    }

    /** Lignes de PR.PR_CREDITOS pour cette agence et ce numero : il en faut exactement une. */
    private int nbCredits;

    private String codEmpresa;
    private String codAgencia;
    private String desAgencia;
    private Long numCredito;
    private String codCliente;
    private String nomCliente;
    private String tipCredito;
    private String desTipCredito;
    private String indEstado;
    private BigDecimal monCredito;
    private BigDecimal monSaldo;
    private BigDecimal tasaInteres;
    private Integer cantCuotas;
    private String perCuota;
    private String tipCuota;
    private String tipCalendario;
    private Integer plazoCredito;
    private LocalDate fecApertura;
    private LocalDate fecVencimiento;

    /** Les colonnes de PR.PR_PLAN_PAGOS, dans l'ordre de la table. */
    @Builder.Default
    private List<String> colonnes = new ArrayList<>();
    /** Colonne -> N, D ou T. */
    @Builder.Default
    private Map<String, String> typesColonnes = new LinkedHashMap<>();
    /** Toutes les lignes du plan, ligne 0 comprise, par numero d'echeance. */
    @Builder.Default
    private List<Map<String, String>> lignes = new ArrayList<>();
    @Builder.Default
    private List<Mouvement> mouvements = new ArrayList<>();

    /** Declencheurs actifs sur PR.PR_PLAN_PAGOS ; null si le catalogue n'a pas pu etre lu. */
    private Integer nbDeclencheurs;
    /** Colonnes automatiques (identite, calculee, rowversion) ; null si le catalogue n'a pas pu etre lu. */
    private Integer nbColonnesAuto;

    private LocalDateTime luLe;
}
