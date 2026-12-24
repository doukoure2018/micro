package io.digiservices.authorizationserver.security;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.digiservices.authorizationserver.model.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.jackson2.SecurityJackson2Modules;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.jackson2.OAuth2AuthorizationServerJackson2Module;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Les sessions OAuth2 rangees en base (V243), et non plus en memoire.
 *
 * <p><b>Pourquoi.</b> Sans ce bean, Spring Authorization Server gardait les autorisations en
 * memoire : chaque deploiement effacait les jetons de renouvellement et deconnectait tous les
 * telephones. Rangees en base, elles survivent aux redemarrages : l'agent se connecte une fois
 * avec son mot de passe, puis rouvre l'application avec son seul code PIN.</p>
 *
 * <p><b>Le principal.</b> L'utilisateur connecte ({@link User}) voyage dans les attributs de
 * l'autorisation, ecrits en JSON. Spring Security refuse de relire une classe qu'il ne connait
 * pas : le mixin ci-dessous la declare. Il ecarte aussi le mot de passe et le secret de double
 * authentification, qui n'ont rien a faire dans cette table — le renouvellement relit l'etat du
 * compte en base (V182), il n'en a pas besoin.</p>
 */
@Configuration
@EnableScheduling
@Slf4j
public class AutorisationsPersistantesConfig {

    private final JdbcTemplate jdbcTemplate;

    public AutorisationsPersistantesConfig(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Bean
    public OAuth2AuthorizationService authorizationService(RegisteredClientRepository clients) {
        JdbcOAuth2AuthorizationService service = new JdbcOAuth2AuthorizationService(jdbcTemplate, clients);
        ObjectMapper mapper = objectMapperDesAutorisations();

        var lecture = new JdbcOAuth2AuthorizationService.OAuth2AuthorizationRowMapper(clients);
        lecture.setObjectMapper(mapper);
        var ecriture = new JdbcOAuth2AuthorizationService.OAuth2AuthorizationParametersMapper();
        ecriture.setObjectMapper(mapper);

        service.setAuthorizationRowMapper(lecture);
        service.setAuthorizationParametersMapper(ecriture);
        return service;
    }

    /** Le JSON des attributs : modules de Spring Security, et notre utilisateur autorise. */
    public static ObjectMapper objectMapperDesAutorisations() {
        ObjectMapper mapper = new ObjectMapper();
        ClassLoader classLoader = JdbcOAuth2AuthorizationService.class.getClassLoader();
        mapper.registerModules(SecurityJackson2Modules.getModules(classLoader));
        mapper.registerModule(new OAuth2AuthorizationServerJackson2Module());
        mapper.addMixIn(User.class, UserMixin.class);
        // Les claims des jetons d'identite sont ranges avec la session. Deux types y passent que
        // Spring Security refuse de relire : un identifiant Long (pointvente_id, application
        // mobile) et une liste figee (rapprochement_points, outil de rapprochement). Refus a la
        // RELECTURE seulement : la connexion reussit, puis /userinfo repond 400 et le
        // renouvellement 500 (panne du 19 au 24/12/2026).
        mapper.addMixIn(Long.class, LongMixin.class);
        mapper.addMixIn(List.of().getClass(), ListeFigeeMixin.class);      // ListN : List.of(), Stream.toList()
        mapper.addMixIn(List.of(0).getClass(), ListeFigeeMixin.class);     // List12 : un ou deux elements
        return mapper;
    }

    /** Declare {@link Long} relisible : la valeur est un simple nombre. */
    abstract static class LongMixin {
    }

    /** Une liste figee ({@code List.of}, {@code Stream.toList}) est relue comme une liste ordinaire. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)
    @JsonDeserialize(using = ListeFigeeDeserializer.class)
    abstract static class ListeFigeeMixin {
    }

    static class ListeFigeeDeserializer extends JsonDeserializer<List<Object>> {
        @Override
        public List<Object> deserialize(JsonParser parser, DeserializationContext contexte) throws IOException {
            ObjectMapper mapper = (ObjectMapper) parser.getCodec();
            JsonNode noeud = mapper.readTree(parser);
            List<Object> liste = new ArrayList<>();
            if (noeud != null && noeud.isArray()) {
                for (JsonNode element : noeud) {
                    liste.add(mapper.readValue(element.traverse(mapper), Object.class));
                }
            } else if (noeud != null && !noeud.isNull()) {
                liste.add(mapper.readValue(noeud.traverse(mapper), Object.class));
            }
            return liste;
        }
    }

    /**
     * Rend {@link User} relisible par Spring Security (type ecrit avec la valeur), champ par
     * champ, SANS mot de passe ni secret MFA.
     */
    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS, include = JsonTypeInfo.As.PROPERTY, property = "@class")
    @JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY,
            getterVisibility = JsonAutoDetect.Visibility.NONE,
            isGetterVisibility = JsonAutoDetect.Visibility.NONE,
            setterVisibility = JsonAutoDetect.Visibility.NONE)
    @JsonIgnoreProperties(value = {"password", "qrCodeSecret", "qrCodeImageUri"}, ignoreUnknown = true)
    abstract static class UserMixin {
    }

    /**
     * Chaque nuit a 03h10 GMT : retire les sessions dont plus aucun jeton n'est valable. Sans
     * purge, la table garderait une ligne par connexion pour toujours.
     */
    @Scheduled(cron = "0 10 3 * * *", zone = "GMT")
    public void purgerLesSessionsPerimees() {
        try {
            int n = jdbcTemplate.update("""
                    DELETE FROM oauth2_authorization
                     WHERE GREATEST(authorization_code_expires_at, access_token_expires_at,
                                    oidc_id_token_expires_at, refresh_token_expires_at)
                           < (now() AT TIME ZONE 'UTC') - INTERVAL '1 day'
                    """);
            log.info("[OAUTH2] {} session(s) perimee(s) purgee(s)", n);
        } catch (Exception e) {
            log.warn("[OAUTH2] purge des sessions perimees en echec : {}", e.getMessage());
        }
    }
}
