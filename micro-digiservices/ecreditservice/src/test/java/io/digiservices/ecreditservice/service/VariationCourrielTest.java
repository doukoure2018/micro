package io.digiservices.ecreditservice.service;

import io.digiservices.ecreditservice.dto.PhotoEcartDtos.ExplicationRecue;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointExcluDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointJour;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCoupleDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationsDto;
import io.digiservices.ecreditservice.repository.SuiviVariationRepository.BilanSemaine;
import io.digiservices.ecreditservice.service.VariationCourrielService.Etat;
import io.digiservices.ecreditservice.service.VariationCourrielService.Section;
import io.digiservices.ecreditservice.service.VariationCourrielService.Type;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Le courriel des variations : ce qu'un directeur lit, et ce qu'il ne doit pas lire.
 *
 * <p>Ce qui est protege ici : aucun numero de compte client ne sort ; le reseau voit les 25 plus
 * fortes variations et le reste compte, une agence voit tout ; un jour sans variation produit
 * quand meme un courriel ; un module sans photo le dit ; une photo incomplete ou une copie SAF
 * non renouvelee sont signalees ; le lien ouvre l'ecran sur la comparaison exacte.</p>
 */
class VariationCourrielTest {

    private static final LocalDate J = LocalDate.of(2026, 11, 26);
    private static final LocalDate R = LocalDate.of(2026, 11, 25);
    private static final String URL = "https://digi-creditrural-io.com/";

    private static PointJour photo(LocalDate jour, boolean complete, LocalDateTime donnees) {
        return new PointJour(jour, "COMPTES", new BigDecimal("8826182619.88"), null, null, 2357, 1163, 1194,
                complete ? 185 : 150, 185, complete, null, donnees, null);
    }

    private static VariationCoupleDto couple(String ps, BigDecimal variation, String verdict) {
        ExplicationRecue o = verdict == null ? null : new ExplicationRecue(R, J, 7, 0, BigDecimal.ZERO, 0, null, 1,
                null, null, null, null, null, null, null, null, null, null, verdict, null, null, null, null);
        return new VariationCoupleDto(ps, "CAISSE " + ps, "AG", "DEL", "24100000000", "CC002",
                BigDecimal.ZERO, variation, variation, null, null, "Écart", "Écart", "Écart aggravé",
                "Comptabilité seule", "l'écart se creuse", null, "A_INSTRUIRE", o);
    }

    private static VariationsDto variations(List<VariationCoupleDto> couples, PointJour photo) {
        return new VariationsDto(photo, photo(R, true, null), new BigDecimal("1000"), 185,
                List.of(new PointExcluDto("951", "SIEGE", true, false)), couples.size(),
                new BigDecimal("203500000"), new BigDecimal("88800000"), null, List.of(), couples);
    }

    private static Etat jour(VariationsDto comptes) {
        return new Etat(Type.JOUR, J, List.of(
                new Section("COMPTES", comptes, Map.of(), null, List.of(), List.of()),
                new Section("CREDITS", null, Map.of(), null, List.of(), List.of()),
                new Section("DAT", variations(List.of(), photo(J, true, null)), Map.of(), null, List.of(), List.of())));
    }

    @Test
    @DisplayName("aucun numero de compte client ne sort, meme cite dans la cause")
    void pasDeCompteClient() {
        String mali = "Baisse de l'écart de 10 000 000,00 : 1 écriture n° 85142377 « ANNUL CORRECTION RETRAIT EN "
                + "COMPTE ESPECE 91300200419401 DU 07/01/2026 »";
        String corps = VariationCourrielService.corpsJour(
                jour(variations(List.of(couple("913", new BigDecimal("-10000000"), mali)), photo(J, true, null))),
                "Réseau", true, URL, false);
        assertFalse(corps.contains("91300200419401"), "le compte client est masque");
        assertTrue(corps.contains("[compte client]"));
        assertTrue(corps.contains("85142377"), "un numero d'ecriture reste lisible");
        assertTrue(corps.contains("24100000000"), "le compte comptable reste lisible");
    }

    @Test
    @DisplayName("le reseau lit les 25 plus fortes et le compte des autres ; une agence lit tout")
    void plafonds() {
        List<VariationCoupleDto> couples = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            couples.add(couple(String.valueOf(100 + i), new BigDecimal(-1000000 - i), null));
        }
        VariationsDto v = variations(couples, photo(J, true, null));
        String reseau = VariationCourrielService.corpsJour(jour(v), "Réseau", true, URL, false);
        assertTrue(reseau.contains("les 25 plus fortes"));
        assertTrue(reseau.contains("5 autre(s) variation(s)"));
        assertFalse(reseau.contains("CAISSE 129"), "la 30e n'est pas detaillee");
        String agence = VariationCourrielService.corpsJour(jour(v), "Votre agence", false, URL, false);
        assertTrue(agence.contains("CAISSE 129"), "une agence voit toutes ses variations");
    }

    @Test
    @DisplayName("un jour sans variation fait un courriel court, un module sans photo le dit")
    void joursCalmes() {
        String corps = VariationCourrielService.corpsJour(jour(variations(List.of(), photo(J, true, null))),
                "Réseau", true, URL, false);
        assertTrue(corps.contains("Aucune variation au-dessus de 1 000 GNF"));
        assertTrue(corps.contains("Pas de photo ce matin pour ce module"), "les credits n'ont pas de photo");
        assertTrue(corps.contains("Un état de toute la semaine vous parvient chaque lundi"));
    }

    @Test
    @DisplayName("photo incomplete et copie SAF non renouvelee sont signalees en tete de section")
    void avertissements() {
        String corps = VariationCourrielService.corpsJour(jour(variations(List.of(couple("612", new BigDecimal("-5000"), null)),
                photo(J, false, LocalDateTime.of(2026, 11, 21, 14, 26)))), "Réseau", true, URL, true);
        assertTrue(corps.contains("Photo incomplète : 150 point(s) de service lu(s) sur 185"));
        assertTrue(corps.contains("la copie de la veille n'a pas été renouvelée"));
        assertTrue(corps.contains("Envoi d'essai"));
    }

    @Test
    @DisplayName("le lien ouvre l'ecran sur la comparaison exacte")
    void lien() {
        VariationsDto v = variations(List.of(), photo(J, true, null));
        assertEquals("https://digi-creditrural-io.com/dashboards/evolution-ecarts?vue=VARIATIONS&module=COMPTES"
                + "&jour=2026-11-26&reference=2026-11-25", VariationCourrielService.lienEcran(URL, "COMPTES", v));
    }

    @Test
    @DisplayName("la semaine : jours de mouvement par couple, jours sans photo, bilan du suivi")
    void semaine() {
        VariationsDto v = variations(List.of(couple("704", new BigDecimal("-183745000"), null)), photo(J, true, null));
        Etat etat = new Etat(Type.SEMAINE, J, List.of(new Section("COMPTES", v, Map.of("704|24100000000", 5),
                new BilanSemaine(4, 2, 1, 3), List.of(photo(R, true, null), photo(J, false, null)),
                List.of(LocalDate.of(2026, 11, 22)))));
        String corps = VariationCourrielService.corpsSemaine(etat, "Réseau", true, URL, false);
        assertTrue(corps.contains(">5<"), "le couple a bouge cinq jours");
        assertTrue(corps.contains("dérive continue"));
        assertTrue(corps.contains("22/11/2026"), "le jour sans photo est nomme");
        assertTrue(corps.contains("Confirmées par la photo du lendemain"));
        assertTrue(corps.contains("8 826,2 M *"), "photo incomplete marquee dans la serie");
        assertFalse(corps.contains("vous parvient chaque lundi"), "le courriel du lundi ne s'annonce pas lui-meme");
    }

    @Test
    @DisplayName("le sujet dit le perimetre, le nombre de variations et les montants")
    void sujet() {
        String s = VariationCourrielService.sujet(Type.JOUR,
                jour(variations(List.of(couple("704", new BigDecimal("-1"), null)), photo(J, true, null))), "Réseau");
        assertEquals("Variations des écarts — 26/11/2026 — Réseau : 1 variation(s), 407,0 M creusés, 177,6 M résorbés", s);
    }

    @Test
    @DisplayName("les agents de credit et d'accueil ne recoivent pas le courriel, meme portes par un departement")
    void pasDAgents() {
        AlerteDestinatairesRepository repo = mock(AlerteDestinatairesRepository.class);
        Destinataire dsig = new Destinataire("dsig@crg.gn", "DSIG", List.of(), 1L, null);
        Destinataire agent = new Destinataire("agent@crg.gn", "Agent", List.of(), 2L, null);
        Destinataire da = new Destinataire("da@crg.gn", "DA", List.of("962"), 3L, 950L);
        Destinataire agentRa = new Destinataire("agent2@crg.gn", "Agent RA", List.of("962"), 4L, 950L);
        when(repo.porteursParRoleOuDepartement("COURRIEL_VARIATIONS")).thenReturn(List.of(dsig, agent));
        when(repo.drs()).thenReturn(List.of());
        when(repo.das()).thenReturn(List.of(da));
        when(repo.ras()).thenReturn(List.of(agentRa));
        when(repo.agentsSansFonctionDeDirection()).thenReturn(Set.of(2L, 4L));
        VariationCourrielService service = new VariationCourrielService(null, null, null, repo, null, null,
                null, null, null, null);
        ReflectionTestUtils.setField(service, "versLeReseau", true);
        assertEquals(List.of("dsig@crg.gn", "da@crg.gn"),
                service.cibles().stream().map(c -> c.d().email()).toList());
    }
}
