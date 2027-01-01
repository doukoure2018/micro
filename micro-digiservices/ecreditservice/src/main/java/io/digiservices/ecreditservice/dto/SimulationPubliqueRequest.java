package io.digiservices.ecreditservice.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Ce que le visiteur de la page publique saisit. Ni taux, ni mode, ni base : ils viennent du
 * produit, et un champ en trop dans la requête est ignoré.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SimulationPubliqueRequest {
    private Long typeCredit;
    private BigDecimal montant;
    private Integer dureeMois;
    private Integer differeMois;
    /** ME, BI, TR ou SE ; null = chaque mois. */
    private String rythme;
    /** null = aujourd'hui. */
    private LocalDate miseEnPlace;
}
