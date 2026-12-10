package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditSyntheseMembreDto;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Profil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La regle Nouveau / Renouvellement vit cote serveur depuis le 10/12/2026. Avant, le
 * navigateur comptait « solde nul = credit solde », sans regarder l'etat SAF : un credit
 * annule le jour de l'octroi faisait un renouvelant d'un client qui n'avait jamais emprunte.
 */
class ProfilRenouvellementTest {

    private static CreditSyntheseMembreDto credit(long numero, String etat, String solde, String decaisse,
                                                  LocalDate ouverture, LocalDate premImp) {
        CreditSyntheseMembreDto c = new CreditSyntheseMembreDto();
        c.setCodAgencia("213");
        c.setNumCredito(numero);
        c.setIndEstado(etat);
        c.setMonCredito(new BigDecimal("5000000"));
        c.setMonDesembolsado(new BigDecimal(decaisse));
        c.setMonSaldo(new BigDecimal(solde));
        c.setFecApertura(ouverture);
        c.setDatPremImp(premImp);
        return c;
    }

    @Test
    @DisplayName("Aucun credit : nouveau client, rang 1")
    void sansCreditNouveau() {
        Profil p = ProfilRenouvellement.calculer(List.of());
        assertEquals("Nouveau", p.getStatutCredit());
        assertEquals(1, p.getRangCredit());
        assertNull(p.getCreditEnCours());
        assertNull(p.getDernierCreditSolde());
    }

    @Test
    @DisplayName("Deux credits soldes : renouvellement de rang 3, le plus recent rappele")
    void deuxSoldes() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(10, "C", "0", "5000000", LocalDate.of(2024, 3, 1), null),
                credit(20, "C", "0", "5000000", LocalDate.of(2025, 6, 1), null)));
        assertEquals("Renouvellement", p.getStatutCredit());
        assertEquals(3, p.getRangCredit());
        assertEquals(2, p.getNbCreditsSoldes());
        assertEquals(0, p.getNbCreditsEnCours());
        assertEquals(20L, p.getDernierCreditSolde().getNumCredito());
        assertNull(p.getCreditEnCours());
    }

    @Test
    @DisplayName("Un credit annule le jour de l'octroi ne fait pas un renouvelant")
    void annuleExclu() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(10, "X", "0", "0", LocalDate.of(2025, 6, 1), null)));
        assertEquals("Nouveau", p.getStatutCredit());
        assertEquals(1, p.getRangCredit());
        assertEquals(1, p.getNbCreditsExclus());
    }

    @Test
    @DisplayName("Transfere et jamais decaisse sont exclus du rang, le solde compte")
    void transfereEtNonDecaisseExclus() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(10, "T", "0", "5000000", LocalDate.of(2023, 1, 1), null),
                credit(11, "D", "0", "0", LocalDate.of(2023, 6, 1), null),
                credit(12, "C", "0", "5000000", LocalDate.of(2024, 1, 1), null)));
        assertEquals("Renouvellement", p.getStatutCredit());
        assertEquals(2, p.getRangCredit());
        assertEquals(2, p.getNbCreditsExclus());
    }

    @Test
    @DisplayName("Un credit encore ouvert : renouvellement quand meme, credit en cours signale")
    void creditEnCoursSignale() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(10, "C", "0", "5000000", LocalDate.of(2024, 1, 1), null),
                credit(30, "D", "1200000", "5000000", LocalDate.of(2026, 2, 1), LocalDate.of(2026, 11, 5))));
        assertEquals("Renouvellement", p.getStatutCredit());
        assertEquals(3, p.getRangCredit());
        assertNotNull(p.getCreditEnCours());
        assertEquals(30L, p.getCreditEnCours().getNumCredito());
        assertEquals(1, p.getNbCreditsEnCours());
        assertTrue(p.getMessage().contains("en cours"));
    }

    @Test
    @DisplayName("Solde nul mais echeance impayee ouverte : le credit n'est pas solde")
    void soldeNulAvecImpayeResteOuvert() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(40, "D", "0", "5000000", LocalDate.of(2025, 9, 1), LocalDate.of(2026, 10, 1))));
        assertFalse(p.getCreditEnCours() == null);
        assertEquals(0, p.getNbCreditsSoldes());
        assertEquals("Renouvellement", p.getStatutCredit());
    }

    @Test
    @DisplayName("Contentieux et apure comptent comme en cours, pas comme soldes")
    void contentieuxEtApureEnCours() {
        Profil p = ProfilRenouvellement.calculer(List.of(
                credit(50, "J", "800000", "5000000", LocalDate.of(2024, 5, 1), LocalDate.of(2025, 1, 1)),
                credit(51, "I", "300000", "5000000", LocalDate.of(2023, 5, 1), null)));
        assertEquals(2, p.getNbCreditsEnCours());
        assertEquals(0, p.getNbCreditsSoldes());
        assertEquals(50L, p.getCreditEnCours().getNumCredito());
    }
}
