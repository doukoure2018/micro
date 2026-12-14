package io.digiservices.ecreditservice.service;

import io.digiservices.ecreditservice.dto.DirectionSyntheseDtos.DelegationDto;
import io.digiservices.ecreditservice.dto.DirectionSyntheseDtos.SemaineDto;
import io.digiservices.ecreditservice.dto.DirectionSyntheseDtos.SyntheseDto;
import io.digiservices.ecreditservice.repository.PortefeuilleRisqueRepository;
import io.digiservices.ecreditservice.service.DirectionSyntheseService.Sens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * La logique de la synthese hebdomadaire qui ne touche pas la base : les bornes de la semaine
 * decrite, le sens des variations, et la mise en forme des montants.
 *
 * <p>Ces trois points decident de ce qu'un directeur lit. Une borne de semaine fausse decale
 * tous les chiffres d'une semaine sans que rien ne le signale ; une couleur a l'envers fait lire
 * une bonne nouvelle comme une mauvaise.</p>
 */
class DirectionSyntheseTest {

    private static final LocalDate LUNDI_2_NOV = LocalDate.of(2026, 11, 2);

    @Test
    @DisplayName("la semaine decrite est toujours la derniere semaine complete")
    void laSemaineDecriteEstLaDerniereComplete() {
        // Envoi du lundi : la semaine qui vient de se clore.
        assertEquals(LocalDate.of(2026, 10, 26),
                DirectionSyntheseService.lundiDeLaSemaineDecrite(LUNDI_2_NOV),
                "un envoi du lundi 2 novembre decrit la semaine du 26 octobre");

        // Un apercu demande en milieu ou en fin de semaine donne la MEME semaine : la synthese
        // ne doit pas changer de perimetre selon le jour ou on la relit.
        for (int jour = 2; jour <= 8; jour++) {
            LocalDate reference = LocalDate.of(2026, 11, jour);
            assertEquals(LocalDate.of(2026, 10, 26),
                    DirectionSyntheseService.lundiDeLaSemaineDecrite(reference),
                    "le " + reference + " doit decrire la semaine du 26 octobre");
        }
        // Et le lundi suivant, la semaine avance d'exactement sept jours.
        assertEquals(LocalDate.of(2026, 11, 2),
                DirectionSyntheseService.lundiDeLaSemaineDecrite(LocalDate.of(2026, 11, 9)));
    }

    @Test
    @DisplayName("le dernier jour ouvre saute le week-end")
    void leDernierJourOuvreSauteLeWeekEnd() {
        // Un lundi : le dernier jour ouvre est le vendredi precedent.
        assertEquals(LocalDate.of(2026, 10, 30),
                DirectionSyntheseService.dernierJourOuvre(LUNDI_2_NOV));
        // Un mardi : la veille suffit.
        assertEquals(LocalDate.of(2026, 11, 2),
                DirectionSyntheseService.dernierJourOuvre(LocalDate.of(2026, 11, 3)));
        // Un dimanche : on remonte au vendredi.
        assertEquals(LocalDate.of(2026, 10, 30),
                DirectionSyntheseService.dernierJourOuvre(LocalDate.of(2026, 11, 1)));
    }

    @Test
    @DisplayName("une variation sans reference n'est pas inventee")
    void uneVariationSansReferenceNEstPasInventee() {
        assertTrue(DirectionSyntheseService.variation(42, null, Sens.NEUTRE).contains("—"),
                "sans semaine precedente, aucune variation n'est affichee");
        assertTrue(DirectionSyntheseService.variation(null, 42, Sens.NEUTRE).contains("—"),
                "sans valeur courante, aucune variation n'est affichee");
        assertTrue(DirectionSyntheseService.variation(42, 42, Sens.NEUTRE).contains("inchangé"));
    }

    @Test
    @DisplayName("la couleur suit le sens du metier, pas le signe")
    void laCouleurSuitLeSensDuMetier() {
        String vert = "#1E6B4F";
        String rouge = "#B3261E";

        // Plus de dossiers accordes : bonne nouvelle, donc vert.
        assertTrue(DirectionSyntheseService.variation(470, 400, Sens.HAUSSE_BONNE).contains(vert));
        assertTrue(DirectionSyntheseService.variation(400, 470, Sens.HAUSSE_BONNE).contains(rouge));

        // Plus d'arretes en retard : mauvaise nouvelle, donc rouge, bien que le signe soit « + ».
        assertTrue(DirectionSyntheseService.variation(19, 12, Sens.BAISSE_BONNE).contains(rouge),
                "une hausse des retards doit etre rouge");
        assertTrue(DirectionSyntheseService.variation(12, 19, Sens.BAISSE_BONNE).contains(vert),
                "une baisse des retards doit etre verte");

        // Le signe est toujours explicite.
        assertTrue(DirectionSyntheseService.variation(470, 400, Sens.HAUSSE_BONNE).contains("+70"));
    }

    @Test
    @DisplayName("un encours se lit en milliards, a la francaise")
    void unEncoursSeLitEnMilliards() {
        assertEquals("233,51 Md", DirectionSyntheseService.milliards(new BigDecimal("233510000000")));
        assertEquals("14,33 Md", DirectionSyntheseService.milliards(new BigDecimal("14330000000")));
        assertEquals("0,00 Md", DirectionSyntheseService.milliards(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("un ecart se lit dans l'unite de la valeur, avec son ecart relatif")
    void unEcartSeLitDansLUniteDeLaValeur() {
        // Un encours : l'ecart est en milliards, pas au franc pres.
        String encours = DirectionSyntheseService.evolution(new BigDecimal("230920000000"),
                new BigDecimal("229732305593"), Sens.HAUSSE_BONNE, true, true);
        assertTrue(encours.contains("+1,19 Md"), encours);
        assertTrue(encours.contains("(+0,5 %)"), encours);
        assertTrue(encours.contains("#1E6B4F"), "un encours qui monte est vert");

        // Un ecart trop petit pour les milliards reste lisible : il est donne en francs.
        String petit = DirectionSyntheseService.evolution(new BigDecimal("1004000000"),
                new BigDecimal("1000000000"), Sens.HAUSSE_BONNE, true, false);
        assertFalse(petit.contains("0,00 Md"), petit);

        // Un nombre : ecart entier, et rouge quand la hausse est une mauvaise nouvelle.
        String retards = DirectionSyntheseService.evolution(4188, 3595, Sens.BAISSE_BONNE, false, true);
        assertTrue(retards.contains("+593") && retards.contains("(+16,5 %)"), retards);
        assertTrue(retards.contains("#B3261E"));

        // Rien a comparer : rien n'est invente, et aucune division par zero.
        assertTrue(DirectionSyntheseService.evolution(42, null, Sens.NEUTRE, false, true).contains("—"));
        assertTrue(DirectionSyntheseService.evolution(42, 0, Sens.NEUTRE, false, true).contains("+42"));
        assertTrue(DirectionSyntheseService.variationTaux(new BigDecimal("7.88"), new BigDecimal("7.62"))
                .contains("+0,26 pt"), "un ecart de taux se dit en points, a la francaise");
    }

    @Test
    @DisplayName("le courriel met la semaine precedente en regard de la semaine decrite")
    void leCourrielMetLesDeuxSemainesEnRegard() {
        PortefeuilleRisqueRepository risque = mock(PortefeuilleRisqueRepository.class);
        when(risque.parametre(anyString())).thenReturn(Optional.empty());
        DirectionSyntheseService service = new DirectionSyntheseService(null, null, null, null, null,
                null, risque, null, null);

        SemaineDto avant = semaine(LocalDate.of(2026, 11, 30), 29109, "229732305593", "17508000000", 278);
        SemaineDto courante = semaine(LocalDate.of(2026, 12, 7), 29356, "230920000000", "18200000000", 3602);
        DelegationDto conakryAvant = delegation("Conakry", "42000000000", "10500000000", 150);
        DelegationDto conakry = delegation("Conakry", "42250000000", "10896000000", 929);

        String corps = service.corps(new SyntheseDto(courante, avant, List.of(conakry),
                List.of(conakryAvant), 0), false);

        // Les deux semaines sont nommees et datees en tete de chaque tableau.
        assertTrue(corps.contains("Semaine précédente<br>30/11 → 06/12"), "la semaine precedente est datee");
        assertTrue(corps.contains("Cette semaine<br>07/12 → 13/12"));
        // Bloc 2 : la valeur d'avant, celle de la semaine, l'ecart.
        assertTrue(corps.contains("29\u202f109") && corps.contains("29\u202f356") && corps.contains("+247"));
        assertTrue(corps.contains("229,73 Md") && corps.contains("230,92 Md") && corps.contains("+1,19 Md"));
        // Bloc 3 : le taux d'avant et celui de la semaine, ecart en points.
        assertTrue(corps.contains("7,62 %") && corps.contains("7,88 %") && corps.contains("+0,26 pt"));
        // Bloc 4 : le flux d'avant face a celui de la semaine.
        assertTrue(corps.contains(">278<") && corps.contains("3\u202f602") && corps.contains("+3\u202f324"));
        // Et le detail par delegation suit la meme regle.
        assertTrue(corps.contains("42,00 Md") && corps.contains("42,25 Md"), "delegation : encours des deux semaines");
        assertTrue(corps.contains("25,00 %") && corps.contains("25,79 %") && corps.contains("+0,79 pt"));

        // Sans semaine de reference, le courriel part quand meme, sans rien inventer.
        String premier = service.corps(new SyntheseDto(courante, null, List.of(conakry), List.of(), 0), false);
        assertTrue(premier.contains("Première synthèse"));
        assertFalse(premier.contains("+247"));
    }

    private static SemaineDto semaine(LocalDate lundi, int credits, String encours, String par30,
                                      int valideesSemaine) {
        BigDecimal e = new BigDecimal(encours);
        BigDecimal t = new BigDecimal(par30);
        return new SemaineDto(lundi, lundi.plusDays(6),
                476, 2968, 7000, 237, 60, 610, 402, 27,
                lundi.plusDays(6), credits, e, 4188, new BigDecimal("16830000000"), 19,
                t, 2931, t, 2687, t, 2572, t, 2473,
                1116, 20429, 500, valideesSemaine, 63,
                lundi.plusDays(4), 158, 3, 23, 3, new BigDecimal("2.2"),
                735, new BigDecimal("7490000000"), null,
                null, null, false);
    }

    private static DelegationDto delegation(String nom, String encours, String par30, int validees) {
        return new DelegationDto(1L, nom, 1054, 29, 108, new BigDecimal("540000000"),
                4082, new BigDecimal(encours), new BigDecimal("9130000000"),
                new BigDecimal(par30), new BigDecimal(par30), 156, validees, 0, 0);
    }
}
