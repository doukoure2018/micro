package io.digiservices.authorizationserver;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.authorizationserver.model.User;
import io.digiservices.authorizationserver.security.AutorisationsPersistantesConfig;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

import java.security.Principal;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Les sessions OAuth2 rangees en base (V243) doivent pouvoir etre RELUES apres un redemarrage :
 * c'est tout l'objet du changement. Le principal (notre {@link User}) voyage en JSON dans les
 * attributs ; sans mixin, Spring Security refuse de le relire et le renouvellement echoue.
 * On verifie aussi qu'aucun mot de passe ni secret MFA n'atterrit dans la table.
 */
class AutorisationsPersistantesTest {

    @Test
    void lePrincipalSurvitAuJsonSansMotDePasseNiSecret() throws Exception {
        User agent = new User();
        agent.setUserId(92L);
        agent.setUserUuid("uuid-92");
        agent.setFirstName("Awa");
        agent.setLastName("Camara");
        agent.setEmail("agent@example.org");
        agent.setPassword("$2a$10$haché");
        agent.setQrCodeSecret("SECRET-MFA");
        agent.setRole("AGENT_CREDIT");
        agent.setEnabled(true);
        agent.setAccountNonLocked(true);

        var authentification = UsernamePasswordAuthenticationToken.authenticated(
                agent, "[PROTECTED]", AuthorityUtils.commaSeparatedStringToAuthorityList("AGENT_CREDIT,user:read"));
        authentification.setDetails(new WebAuthenticationDetails("10.0.0.1", null));

        var demande = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://exemple/oauth2/authorize")
                .clientId("mobile-app-client")
                .redirectUri("com.digiservices.digicrg://oauth2redirect")
                .scopes(Set.of("openid", "agent_profile"))
                .state("etat")
                .build();

        Map<String, Object> attributs = new HashMap<>();
        attributs.put(Principal.class.getName(), authentification);
        attributs.put(OAuth2AuthorizationRequest.class.getName(), demande);

        ObjectMapper mapper = AutorisationsPersistantesConfig.objectMapperDesAutorisations();
        String json = mapper.writeValueAsString(attributs);

        assertFalse(json.contains("haché"), "le mot de passe ne doit pas etre range");
        assertFalse(json.contains("SECRET-MFA"), "le secret MFA ne doit pas etre range");

        Map<String, Object> relus = mapper.readValue(json, new TypeReference<>() { });
        var principal = assertInstanceOf(UsernamePasswordAuthenticationToken.class,
                relus.get(Principal.class.getName()));
        User relu = assertInstanceOf(User.class, principal.getPrincipal());
        assertEquals(92L, relu.getUserId());
        assertEquals("uuid-92", relu.getUserUuid());
        assertEquals("AGENT_CREDIT", relu.getRole());
        assertTrue(relu.isEnabled());
        assertEquals(2, principal.getAuthorities().size());
        assertInstanceOf(OAuth2AuthorizationRequest.class, relus.get(OAuth2AuthorizationRequest.class.getName()));
    }
}
