package io.digiservices.ecreditservice.ia;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DossierPourIaTest {

    private static Map<String, Object> synthese() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("objectCredit", "Achat de stock de riz");
        s.put("montantDemande", new BigDecimal("30000000.00"));
        s.put("dureeDemande", 12);
        s.put("tauxInteret", new BigDecimal("2.50"));
        s.put("echeance", new BigDecimal("3250000"));
        s.put("propositionSaisie", true);
        s.put("montantPropose", 25000000);
        s.put("echeanceProposee", "2708333.33");
        s.put("stocksN1", new BigDecimal("18000000"));
        s.put("stocksN", new BigDecimal("22000000"));
        s.put("chiffreAffairesN", new BigDecimal("13500000"));
        s.put("calcR1Sollicite", new BigDecimal("0.17"));
        s.put("calcR1Propose", new BigDecimal("0.2049"));
        s.put("calcR6Sollicite", new BigDecimal("1.4"));
        return s;
    }

    @Test
    void metEnFormeLesMontantsLesRatiosEtLaProposition() {
        String t = DossierPourIa.construire(4242L, synthese(), Map.of("genre", "Feminin", "age", 41),
                List.of(Map.of("type_garantie", "Surete Reelles", "description_garantie", "Moto",
                        "valeur_garantie", new BigDecimal("12000000"), "valeur_emprunte", new BigDecimal("8000000"))),
                List.of(Map.of("activite", "Commerce", "age", 45)));

        assertThat(t).contains("Dossier de crédit individuel n° 4242");
        assertThat(t).contains("- Genre : Feminin").contains("- Âge : 41 ans");
        assertThat(t).contains("- Montant demandé : 30 000 000 GNF");
        assertThat(t).contains("- Montant proposé : 25 000 000 GNF");
        assertThat(t).contains("- Première échéance proposée : 2 708 333 GNF");
        assertThat(t).contains("- Stocks : 18 000 000 / 22 000 000");
        assertThat(t).contains("- Chiffre d'affaires : non renseigné / 13 500 000 / non renseigné");
        assertThat(t).contains("R1 capacité de remboursement (sollicité / proposé) : 17 % / 20 %");
        assertThat(t).contains("R6 couverture par les garanties (sollicité / proposé) : 140 % / non calculé");
        assertThat(t).contains("Surete Reelles : Moto ; valeur 12 000 000 GNF ; valeur retenue 8 000 000 GNF");
        assertThat(t).contains("Cautions personnelles : 1");
    }

    @Test
    void sansPropositionSaisieLeDitClairement() {
        Map<String, Object> s = synthese();
        s.put("propositionSaisie", false);
        String t = DossierPourIa.construire(1L, s, Map.of(), List.of(), List.of());

        assertThat(t).contains("Aucune proposition saisie").doesNotContain("Montant proposé");
        assertThat(t).contains("Aucune garantie matérielle enregistrée").contains("Cautions personnelles : 0");
    }

    /** Meme si une identite arrivait par erreur dans les donnees, elle ne part pas : seuls les champs nommes sont lus. */
    @Test
    void neRecopieJamaisUneIdentite() {
        Map<String, Object> profil = new LinkedHashMap<>();
        profil.put("genre", "Masculin");
        profil.put("nom", "CAMARA");
        profil.put("prenom", "Mamadou");
        profil.put("telephone", "622000000");
        profil.put("numero_membre", "01234567890");
        Map<String, Object> caution = new LinkedHashMap<>();
        caution.put("nom", "BARRY");
        caution.put("telephone", "655111111");
        caution.put("activite", "Commerce");

        String t = DossierPourIa.construire(7L, synthese(), profil, List.of(), List.of(caution));

        assertThat(t).doesNotContain("CAMARA").doesNotContain("Mamadou").doesNotContain("622000000")
                .doesNotContain("01234567890").doesNotContain("BARRY").doesNotContain("655111111");
    }

    /**
     * Le SDK derive le schema JSON du record et verifie la version de Jackson fournie par Spring Boot :
     * cette construction echoue a l'execution si l'un des deux est incompatible. Aucun appel reseau.
     */
    @Test
    void laRequeteStructureeSeConstruitAvecLeJacksonDeSpringBoot() {
        StructuredMessageCreateParams<SyntheseDossierIa> requete = MessageCreateParams.builder()
                .model("claude-opus-5-5")
                .maxTokens(16000L)
                .system("prompt")
                .outputConfig(SyntheseDossierIa.class, BetaOutputConfig.Effort.of("low"))
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .addUserMessage("dossier")
                .build();
        AnthropicClient client = AnthropicOkHttpClient.builder().apiKey("cle-de-test").build();

        assertThat(requete).isNotNull();
        assertThat(client).isNotNull();
    }
}
