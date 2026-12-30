package io.digiservices.ecreditservice.dto;

import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;

/** Un type de crédit de SAF ouvert au simulateur, avec les valeurs habituelles lues dans son catalogue. */
@Getter
@Builder
public class ProduitSimulateurDto {
    /** TIP_CREDITO. */
    private Long code;
    private String libelle;
    /** Taux annuel du catalogue, en % ; null si le catalogue n'en porte pas. */
    private BigDecimal tauxAnnuel;
    /** FORFAIT_360 (calendrier 2) ou REEL_365 (calendrier 1). */
    private String base;
    /** DEGRESSIF (type d'échéance 1) ou LINEAIRE (type 7). */
    private String mode;
    /** Plafonds du catalogue ; null = non renseigné. */
    private BigDecimal montantMin;
    private BigDecimal montantMax;
    /** Durée maximale en jours (PLAZO_MAX) ; null = non renseignée. */
    private Long dureeMaxJours;
    /** Vrai pour les crédits agricoles (CAS, CAS-R) : règle de dates du 18/09/2026. */
    private boolean agricole;
}
