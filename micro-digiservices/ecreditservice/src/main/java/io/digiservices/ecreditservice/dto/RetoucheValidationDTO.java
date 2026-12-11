package io.digiservices.ecreditservice.dto;

import io.digiservices.clients.domain.UpdateFicheSignaletiqueDTO;
import io.digiservices.clients.domain.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.stream.Collectors;

/**
 * V238 — une correction de personne physique retouchee par le valideur, puis validee en un seul
 * envoi. {@code fiche} = la saisie de l'agent avec les retouches du valideur appliquees ;
 * {@code champs} = ce que le valideur a change, pour la trace et pour l'agent.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetoucheValidationDTO {

    @NotNull
    @Valid
    private UpdateFicheSignaletiqueDTO fiche;

    @NotEmpty
    private List<ChampRetouche> champs;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChampRetouche {
        private String champ;           // nom du champ (numId, fecVencim, …)
        private String libelle;         // libelle affiche (« Numero ID »)
        private String valeurAgent;     // ce que l'agent avait saisi
        private String valeurValideur;  // ce que le valideur a mis a la place
    }

    /** Les libelles des champs retouches, separes par des virgules, pour le motif et la notification. */
    public String libellesChamps() {
        return champs.stream()
                .map(c -> c.getLibelle() == null || c.getLibelle().isBlank() ? c.getChamp() : c.getLibelle())
                .collect(Collectors.joining(", "));
    }

    /** Le libelle du motif de correction VALIDE : il nomme le valideur et les champs retouches. */
    public String libelleMotif(User validateur) {
        String qui = validateur == null ? "le valideur"
                : (String.valueOf(validateur.getFirstName() == null ? "" : validateur.getFirstName()) + " "
                + String.valueOf(validateur.getLastName() == null ? "" : validateur.getLastName())).trim();
        return "Correction validée et appliquée dans le système SAF après retouche de " + champs.size()
                + (champs.size() > 1 ? " champs" : " champ") + " par " + qui + " : " + libellesChamps();
    }
}
