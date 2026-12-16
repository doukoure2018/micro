package io.digiservices.ecreditservice.ia;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * Synthese IA du dossier de credit (V241), telle que le modele la rend en sortie structuree.
 * Le schema JSON envoye a l'API est derive de ce record : un champ ajoute ici change la reponse.
 */
public record SyntheseDossierIa(
        @JsonPropertyDescription("Trois phrases au plus : le membre, l'activite, la demande et l'enjeu principal.")
        String resume,
        @JsonPropertyDescription("Trois points forts au plus, une phrase chacun.")
        List<String> pointsForts,
        @JsonPropertyDescription("Cinq points de vigilance au plus, du plus grave au moins grave, une phrase chacun.")
        List<String> vigilances,
        @JsonPropertyDescription("Cinq incoherences ou informations manquantes au plus, une phrase chacune.")
        List<String> incoherences,
        @JsonPropertyDescription("Cinq questions au plus a poser avant de decider.")
        List<Question> questions) {

    public enum Destinataire { MEMBRE, AGENT }

    public record Question(
            @JsonPropertyDescription("A qui poser la question : MEMBRE ou AGENT.")
            Destinataire destinataire,
            @JsonPropertyDescription("La question, en une phrase.")
            String texte) {
    }
}
