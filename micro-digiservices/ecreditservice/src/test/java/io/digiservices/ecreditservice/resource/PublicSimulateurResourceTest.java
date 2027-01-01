package io.digiservices.ecreditservice.resource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.UserClient;
import io.digiservices.ecreditservice.service.LimiteAppelsPublics;
import io.digiservices.ecreditservice.service.SimulateurCatalogue;
import io.digiservices.ecreditservice.service.SimulateurCreditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Les deux adresses publiques du simulateur, telles que le navigateur les appelle : la forme
 * des réponses, l'impossibilité de changer le taux depuis la requête, et le frein d'appels.
 */
class PublicSimulateurResourceTest {

    private MockMvc mvc;
    private EbankingClient ebankingClient;
    private UserClient userClient;

    @BeforeEach
    void preparer() {
        ebankingClient = mock(EbankingClient.class);
        userClient = mock(UserClient.class);
        SimulateurCreditService service = new SimulateurCreditService(userClient, new SimulateurCatalogue(ebankingClient));
        LimiteAppelsPublics limite = new LimiteAppelsPublics();
        ReflectionTestUtils.setField(limite, "parAdresse", 3);
        ReflectionTestUtils.setField(limite, "total", 1000);
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new PublicSimulateurResource(service, limite))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
    }

    @Test
    void produits_sansCompteNiSaf() throws Exception {
        mvc.perform(get("/ecredit/public/simulateur/produits"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.produits.length()").value(9))
                .andExpect(jsonPath("$.data.produits[0].libelle").value("Crédit commerciale solidaire"))
                .andExpect(jsonPath("$.data.produits[0].tauxMensuel").value(3))
                .andExpect(jsonPath("$.data.produits[0].frais").value("6 % du montant"))
                .andExpect(jsonPath("$.data.rythmes.length()").value(4));
        verifyNoInteractions(ebankingClient, userClient);
    }

    @Test
    void echeancier_leTauxNeVientJamaisDeLaRequete() throws Exception {
        // Le corps tente d'imposer un taux, un mode et une base : ils sont ignorés
        String corps = """
                {"typeCredit":3,"montant":10000000,"dureeMois":12,"differeMois":0,"rythme":"ME",
                 "tauxAnnuel":1,"mode":"IN_FINE","base":"REEL_365","premiereEcheance":"2030-01-01"}""";
        mvc.perform(post("/ecredit/public/simulateur/echeancier").contentType(MediaType.APPLICATION_JSON).content(corps))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.simulation.tauxAnnuel").value(36))
                .andExpect(jsonPath("$.data.simulation.mode").value("DEGRESSIF"))
                .andExpect(jsonPath("$.data.simulation.nombreEcheances").value(12))
                .andExpect(jsonPath("$.data.simulation.totalInterets").value(1950000.00))
                .andExpect(jsonPath("$.data.simulation.totalFrais").value(600000.00))
                .andExpect(jsonPath("$.data.simulation.montantNet").value(9400000.00))
                .andExpect(jsonPath("$.data.simulation.coutTotal").value(2550000.00))
                .andExpect(jsonPath("$.data.simulation.frais.length()").value(4))
                .andExpect(jsonPath("$.data.simulation.reperesSaf").doesNotExist())
                .andExpect(jsonPath("$.data.simulation.lignes[0].dateEcheance").isString());
        verifyNoInteractions(ebankingClient, userClient);
    }

    @Test
    void tropDAppelsDepuisLaMemeAdresse() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/ecredit/public/simulateur/produits").header("X-Forwarded-For", "41.0.0.7, 10.0.0.1"))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/ecredit/public/simulateur/produits").header("X-Forwarded-For", "41.0.0.7"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Trop de simulations en peu de temps. Réessayez dans une minute."));
        // Une autre adresse passe encore
        mvc.perform(get("/ecredit/public/simulateur/produits").header("X-Forwarded-For", "41.0.0.8"))
                .andExpect(status().isOk());
    }
}
