package io.digiservices.ecreditservice.dto;

import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;

/** Un type de crédit tel que la page publique le présente avant tout calcul. */
@Getter
@Builder
public class ProduitPublicDto {
    /** TIP_CREDITO. */
    private long code;
    private String libelle;
    /** Taux par mois, en % (3 = 3 % par mois). */
    private BigDecimal tauxMensuel;
    /** DEGRESSIF ou LINEAIRE : sert à choisir la phrase d'explication. */
    private String mode;
    private int dureeMaxMois;
    /** Le total des frais retenus à l'ouverture, en clair : « 6 % du montant », « 10 000 GNF ». */
    private String frais;
}
