package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.EcheanceDto;
import io.digiservices.clients.portefeuille.RetablissementCreditCloture;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RetablissementCreditClotureTest {

    private static EcheanceDto echeance(int n, long capital, long interets) {
        return EcheanceDto.builder().numCuota(n).salPrincipal(BigDecimal.valueOf(capital))
                .salInt(BigDecimal.valueOf(interets)).indEstado("A").build();
    }

    private static DossierCreditClotureSafDto.DossierCreditClotureSafDtoBuilder cloture() {
        return DossierCreditClotureSafDto.builder().numCredito(532224L).indEstado("C")
                .monSaldo(BigDecimal.ZERO).monCredito(BigDecimal.valueOf(16_500_000));
    }

    @Test
    void creditClotureSansPaiement_leSoldeReprendLeCapitalOuvert() {
        var s = RetablissementCreditCloture.simuler(cloture()
                .echeancesOuvertes(List.of(echeance(1, 8_250_000, 1_485_000), echeance(2, 8_250_000, 247_500)))
                .soldeCompteRemb(BigDecimal.valueOf(18_232_500)).build());

        assertThat(s.isEligible()).isTrue();
        assertThat(s.getMotifRefus()).isNull();
        assertThat(s.getEtatAvant()).isEqualTo("C");
        assertThat(s.getEtatApres()).isEqualTo("D");
        assertThat(s.getSoldeApres()).isEqualByComparingTo("16500000");
        assertThat(s.getInteretsOuverts()).isEqualByComparingTo("1732500");
        assertThat(s.getResteTotal()).isEqualByComparingTo("18232500");
        assertThat(s.isInteretsSeuls()).isFalse();
        assertThat(s.isCompteCouvreLeReste()).isTrue();
        assertThat(s.getControles()).allMatch(c -> c.isPasse());
    }

    @Test
    void interetsSeuls_leCreditEstRetabliAvecUnSoldeNul() {
        var s = RetablissementCreditCloture.simuler(cloture()
                .echeancesOuvertes(List.of(echeance(6, 0, 310_000))).build());

        assertThat(s.isEligible()).isTrue();
        assertThat(s.isInteretsSeuls()).isTrue();
        assertThat(s.getEtatApres()).isEqualTo("D");
        assertThat(s.getSoldeApres()).isEqualByComparingTo("0");
    }

    @Test
    void creditDejaRouvertOuSansResteDu_estRefuse() {
        var rouvert = RetablissementCreditCloture.simuler(cloture().indEstado("D")
                .monSaldo(BigDecimal.valueOf(5_000_000))
                .echeancesOuvertes(List.of(echeance(1, 5_000_000, 0))).build());
        assertThat(rouvert.isEligible()).isFalse();
        assertThat(rouvert.getEtatApres()).isNull();
        assertThat(rouvert.getMotifRefus()).contains("n'est plus clôturé");

        var solde = RetablissementCreditCloture.simuler(cloture().echeancesOuvertes(List.of()).build());
        assertThat(solde.isEligible()).isFalse();
        assertThat(solde.getMotifRefus()).contains("Plus rien n'est dû");

        var zero = RetablissementCreditCloture.simuler(cloture()
                .echeancesOuvertes(List.of(echeance(3, 0, 0))).build());
        assertThat(zero.isEligible()).isFalse();
    }

    @Test
    void capitalOuvertAuDessusDuMontantOctroye_estRefuse() {
        var s = RetablissementCreditCloture.simuler(cloture()
                .echeancesOuvertes(List.of(echeance(1, 20_000_000, 0))).build());
        assertThat(s.isEligible()).isFalse();
        assertThat(s.getMotifRefus()).contains("dépasse le montant octroyé");
    }

    @Test
    void refinancementProbable_estEligibleMaisBloque() {
        var s = RetablissementCreditCloture.simuler(cloture().creditSuivant(540_001L)
                .echeancesOuvertes(List.of(echeance(1, 8_250_000, 0))).build());
        assertThat(s.isEligible()).isTrue();
        assertThat(s.isBloqueRefinancement()).isTrue();
        assertThat(s.getMotifRefus()).contains("crédit suivant");
    }
}
