package io.digiservices.clients.portefeuille;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** L'issue d'une ecriture du plan : ecrit, ou refuse avec sa raison. Un refus n'a rien modifie. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PlanCreditEcritureResultat {

    private boolean ecrit;
    /** La raison du refus, en une phrase ; null quand le plan est ecrit. */
    private String refus;
    private int lignesModifiees;
    private int lignesAjoutees;
    private int lignesSupprimees;

    public static PlanCreditEcritureResultat refuse(String raison) {
        return PlanCreditEcritureResultat.builder().ecrit(false).refus(raison).build();
    }
}
