package io.digiservices.ecreditservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.openfeign.FeignClientProperties;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le délai du client portefeuille doit se lire sous le préfixe d'OpenFeign 4
 * (spring.cloud.openfeign.client.config.&lt;contextId&gt;) et dépasser le délai des requêtes
 * lentes d'ebanking (110 s). Incident du 15/12/2026 : sous l'ancien préfixe, ignoré,
 * l'alerte des crédits clôturés avec reste dû était coupée à 60 s.
 */
class FeignDelaiPortefeuilleTest {

    @Test
    void leClientPortefeuilleAttendPlusQueLesRequetesLentesDEbanking() throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                .forEach(env.getPropertySources()::addLast);

        FeignClientProperties props = Binder.get(env)
                .bind("spring.cloud.openfeign.client", FeignClientProperties.class)
                .orElseThrow(() -> new AssertionError("aucun réglage spring.cloud.openfeign.client"));

        FeignClientProperties.FeignClientConfiguration portefeuille = props.getConfig().get("ebankingPortefeuilleClient");
        assertThat(portefeuille).as("réglage du contextId ebankingPortefeuilleClient").isNotNull();
        assertThat(portefeuille.getReadTimeout()).isGreaterThan(110_000);
    }
}
