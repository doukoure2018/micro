package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Fiche;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.ReleveFait;
import io.digiservices.ecreditservice.repository.PortefeuillePerimetreRepository;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Filtres;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Portee;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Situation;
import io.digiservices.ecreditservice.utils.MembreAnomalieExcelUtils;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** L'ecran des membres en anomalie : qui voit quoi, ce que comptent les tuiles, ce que retient la liste. */
class MembreAnomalieSuiviServiceTest {

    private static final OffsetDateTime MAINTENANT = OffsetDateTime.parse("2026-12-10T10:00:00Z");
    private static final LocalDateTime COPIE_HIER = LocalDateTime.of(2026, 12, 9, 17, 20);
    private static final LocalDateTime COPIE_ANCIENNE = LocalDateTime.of(2026, 12, 4, 14, 16);
    private static final Portee RESEAU = new Portee(true, Set.of(), "tout le réseau");

    private static Fiche fiche(long id, String membre, String ps, String anomalies, String usager,
                               LocalDateTime copie, String detecte, String corrige, String motif) {
        return new Fiche(id, membre, "NOM " + membre, ps, "CAISSE " + ps, LocalDate.of(2026, 12, 4), anomalies,
                anomalies, usager, usager == null ? null : "AGENT " + usager, usager == null ? null : "COMPTE",
                null, OffsetDateTime.parse(detecte), copie,
                corrige == null ? null : OffsetDateTime.parse(corrige), null, motif, null, null);
    }

    private static List<Fiche> journal() {
        return List.of(
                fiche(1, "95200000001", "952", "EXPIRATION", "CFANTA952", COPIE_ANCIENNE, "2026-12-05T09:30:00Z", null, null),
                fiche(2, "95200000002", "952", "EXPIRATION,SECTEUR", "CRGK07TL", COPIE_HIER, "2026-12-10T09:30:00Z", null, null),
                fiche(3, "12100000003", "121", "NAISSANCE", null, COPIE_HIER, "2026-12-10T09:30:00Z", null, null),
                fiche(4, "12100000004", "121", "EXPIRATION", "X121", COPIE_ANCIENNE, "2026-12-05T09:30:00Z",
                        "2026-12-08T09:30:00Z", "CORRIGE"),
                fiche(5, "95200000005", "952", "PIECE", "CFANTA952", COPIE_ANCIENNE, "2026-12-05T09:30:00Z",
                        "2026-12-07T09:30:00Z", "DISPARU"));
    }

    private static List<ReleveFait> releves() {
        return List.of(new ReleveFait(MAINTENANT.minusMinutes(30), "FAIT", COPIE_HIER, 60, 3, 2, 0, 9));
    }

    @Test
    @DisplayName("les tuiles comptent tout le perimetre : ouvertes, nouvelles du dernier releve, corrigees, delai")
    void tuiles() {
        Situation s = MembreAnomalieSuiviService.composer(RESEAU, journal(), releves(), null, MAINTENANT, "2026-12-04");
        assertEquals(3, s.nbOuvertes());
        assertEquals(2, s.nbNouvelles(), "entrees par la sauvegarde du dernier releve");
        assertEquals(5, s.plusAncienJours());
        assertEquals(1, s.nbCorrigees30j());
        assertEquals(1, s.nbDisparues30j(), "un membre que SAF ne rend plus n'est pas une correction");
        assertEquals(3.0, s.delaiMoyenJours(), "du 5 au 8 decembre");
        assertEquals(3, s.lignes().size(), "par defaut la liste ne montre que les fiches en anomalie");
        assertEquals("95200000001", s.lignes().get(0).codCliente(), "la plus ancienne en tete");
        assertEquals("952", s.parPointService().get(0).cle());
        assertEquals(2, s.parPointService().get(0).nb());
        assertEquals("EXPIRATION", s.parAnomalie().get(0).cle());
        assertEquals(2, s.parAnomalie().get(0).nb(), "la fiche a deux anomalies compte dans les deux lignes");
        assertTrue(s.parUsager().stream().anyMatch(g -> "(inconnu)".equals(g.cle())));
        assertFalse(s.sauvegardeNonRenouvelee());
    }

    @Test
    @DisplayName("un directeur d'agence ne voit que ses points de service, tuiles comprises")
    void perimetreDuDirecteurDAgence() {
        Portee agence = new Portee(false, Set.of("121"), "votre agence");
        Situation s = MembreAnomalieSuiviService.composer(agence, journal(), releves(),
                new Filtres("TOUTES", null, null, null, null, false), MAINTENANT, "2026-12-04");
        assertEquals(1, s.nbOuvertes());
        assertEquals(2, s.lignes().size());
        assertTrue(s.lignes().stream().allMatch(l -> "121".equals(l.codAgence())));
        assertEquals(1, s.parPointService().size());
        assertFalse(s.toutReseau());
    }

    @Test
    @DisplayName("les filtres ne touchent que la liste : etat, point de service, usager, anomalie, recherche")
    void filtres() {
        Situation corrigees = MembreAnomalieSuiviService.composer(RESEAU, journal(), releves(),
                new Filtres("CORRIGEES", null, null, null, null, false), MAINTENANT, "2026-12-04");
        assertEquals(2, corrigees.lignes().size());
        assertEquals(3, corrigees.nbOuvertes(), "la tuile ne suit pas le filtre");

        assertEquals(1, liste(new Filtres(null, null, null, "SECTEUR", null, false)));
        assertEquals(2, liste(new Filtres(null, "952", null, null, null, false)));
        assertEquals(1, liste(new Filtres(null, null, "cfanta952", null, null, false)));
        assertEquals(1, liste(new Filtres(null, null, "(inconnu)", null, null, false)));
        assertEquals(1, liste(new Filtres(null, null, null, null, "0000003", false)));
    }

    private static int liste(Filtres f) {
        return MembreAnomalieSuiviService.composer(RESEAU, journal(), releves(), f, MAINTENANT, "2026-12-04")
                .lignes().size();
    }

    @Test
    @DisplayName("l'usager d'un autre point de service est signale, un code de kiosque ne l'est pas")
    void usagerDUnAutrePointDeService() {
        Situation s = MembreAnomalieSuiviService.composer(RESEAU, List.of(
                fiche(1, "95200000001", "952", "EXPIRATION", "CFANTA128", COPIE_HIER, "2026-12-10T09:30:00Z", null, null),
                fiche(2, "95200000002", "952", "EXPIRATION", "CRGK07TL", COPIE_HIER, "2026-12-10T09:30:00Z", null, null)),
                releves(), null, MAINTENANT, "2026-12-04");
        assertTrue(s.lignes().stream().filter(l -> l.id() == 1).findFirst().orElseThrow().usagerAutrePointService());
        assertFalse(s.lignes().stream().filter(l -> l.id() == 2).findFirst().orElseThrow().usagerAutrePointService());
    }

    @Test
    @DisplayName("la rubrique du courriel voit le reseau ; la rubrique de suivi borne le DA a son agence et le DR a sa delegation")
    void portee() {
        HabilitationService habilitations = mock(HabilitationService.class);
        UserClient users = mock(UserClient.class);
        PortefeuillePerimetreRepository perimetre = mock(PortefeuillePerimetreRepository.class);
        MembreAnomalieSuiviService service = new MembreAnomalieSuiviService(
                mock(MembreAnomalieRepository.class), habilitations, users, perimetre);

        when(habilitations.peutUneDe("dsig", "ANOMALIES_MEMBRES", "AUDIT_CLIENTELE")).thenReturn(true);
        assertTrue(service.portee("dsig").reseau());

        User da = new User();
        da.setRole("DA");
        da.setAgenceId(8L);
        when(users.getUserByUuid("da")).thenReturn(da);
        when(perimetre.codesParAgence(8L)).thenReturn(Set.of("952", "957"));
        Portee p = service.portee("da");
        assertFalse(p.reseau());
        assertTrue(p.couvre("957"));
        assertFalse(p.couvre("121"));

        User dr = new User();
        dr.setRole("DR");
        dr.setDelegationId(2L);
        when(users.getUserByUuid("dr")).thenReturn(dr);
        when(perimetre.codesParDelegation(2L)).thenReturn(Set.of("121"));
        assertTrue(service.portee("dr").couvre("121"));

        User de = new User();
        de.setRole("MANAGER");
        de.setService("DE");
        when(users.getUserByUuid("de")).thenReturn(de);
        assertTrue(service.portee("de").reseau());

        doThrow(new ApiException("Vous n'avez pas accès à cet écran"))
                .when(habilitations).exiger("agent", "ANOMALIES_MEMBRES_SUIVI");
        assertThrows(ApiException.class, () -> service.portee("agent"));
    }

    @Test
    @DisplayName("le classeur porte quatre feuilles et une ligne par fiche, sans police systeme")
    void classeur() throws Exception {
        Situation s = MembreAnomalieSuiviService.composer(RESEAU, journal(), releves(),
                new Filtres("TOUTES", null, null, null, null, false), MAINTENANT, "2026-12-04");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(MembreAnomalieExcelUtils.classeur(s)))) {
            assertEquals(4, wb.getNumberOfSheets());
            assertEquals(4 + 5 - 1, wb.getSheet("Membres").getLastRowNum());
            assertEquals("Corrigé le", wb.getSheet("Membres").getRow(3).getCell(15).getStringCellValue());
        }
    }
}
