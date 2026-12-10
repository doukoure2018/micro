package io.digiservices.clients.portefeuille;

import io.digiservices.clients.domain.EvaluationRisqueDTO;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Les credits SAF d'un membre et son score de confiance, en une seule lecture de la
 * sauvegarde. {@code dateCopie} date les donnees : l'ecran la montre pour que l'agent sache
 * qu'un credit solde ce matin n'y figure pas encore.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SyntheseCreditsMembreDto {
    private String codCliente;
    private LocalDateTime dateCopie;
    private List<CreditSyntheseMembreDto> credits;
    private EvaluationRisqueDTO evaluationRisque;
}
