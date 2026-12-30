package io.digiservices.ecreditservice.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Paramètres saisis à l'écran du simulateur de crédit. Tout ce qui est nul reprend la valeur du produit. */
@Data
public class SimulationCreditRequest {
    /** TIP_CREDITO de SAF ; null = saisie libre (catalogue indisponible). */
    private Long typeCredit;
    private BigDecimal montant;
    /** Taux annuel en % ; null = taux du produit. */
    private BigDecimal tauxAnnuel;
    private Integer dureeMois;
    private Integer differeMois;
    /** ME, BI, TR, CU, SE ou AN ; null = mensuelle. */
    private String periodicite;
    /** null = aujourd'hui. */
    private LocalDate miseEnPlace;
    /** null = calculée. */
    private LocalDate premiereEcheance;
    /** FORFAIT_360 ou REEL_365 ; null = base du produit. */
    private String base;
    /** DEGRESSIF ou LINEAIRE ; null = mode du produit. */
    private String mode;
    /** Calcul inverse uniquement : ce que le membre peut payer par échéance. */
    private BigDecimal echeanceSupportable;
}
