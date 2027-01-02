package io.digiservices.clients.portefeuille;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Ce qu'ecreditservice demande a ebanking d'ecrire dans PR.PR_PLAN_PAGOS (reconstitution du plan,
 * lot 2). L'appelant dit ce qu'il a VU du credit et ce qu'il veut OBTENIR : ebanking relit SAF sous
 * verrou, refuse si quoi que ce soit a change, ecrit, puis relit. Tout ou rien.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class PlanCreditEcritureDto {

    private String codEmpresa;
    private String codAgencia;
    private Long numCredito;

    // ---- ce que l'appelant a vu du credit
    private String indEstado;
    private BigDecimal monSaldo;
    private Integer cantCuotas;
    private Integer nbMouvements;
    private BigDecimal capitalMouvements;
    private BigDecimal interetsMouvements;

    /** Les colonnes de PR.PR_PLAN_PAGOS telles que l'appelant les a lues, dans l'ordre de la table. */
    private List<String> colonnes;
    /** Le plan que SAF doit porter au moment de l'ecriture, ligne pour ligne. */
    private List<Map<String, String>> lignesAttendues;
    /** Le plan a obtenir. */
    private List<Map<String, String>> lignesCibles;

    /**
     * Faux : reconstitution (mise a jour et ajout, jamais de suppression, les egalites du script
     * sont exigees). Vrai : retour a l'etat initial (les lignes ajoutees sont retirees).
     */
    private boolean retour;
}
