package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Les regles de l'alerte « membres en anomalie », etalonnees sur l'export BI de KALOUM du 03/12/2026. */
class MembreAnomalieVerdictTest {

    private static final Set<String> DEFAUT = Set.of(MembreAnomalieVerdict.CRITERES_PAR_DEFAUT.split(","));

    /** Une fiche conforme : chaque test n'en abime qu'un champ. */
    private static MembreAnomalieDto conforme() {
        return new MembreAnomalieDto("95200360579", "FANTA DIABATE", "952", "CAISSE DE MATOTO",
                LocalDate.of(2026, 12, 4), "623169221", "105", "102", LocalDate.of(1990, 1, 1),
                1, 0, 0, "95201400012345", "CFANTA128", "FANTA CAMARA-128", LocalDate.of(2026, 12, 4), 1,
                "CFANTA128", "FANTA CAMARA-128");
    }

    private static List<String> verdict(MembreAnomalieDto m) {
        return MembreAnomalieVerdict.anomalies(m, DEFAUT, 93);
    }

    @Test
    @DisplayName("une fiche complete n'est pas en anomalie")
    void ficheConforme() {
        assertTrue(verdict(conforme()).isEmpty());
    }

    @Test
    @DisplayName("la date d'expiration absente, cause de neuf anomalies sur dix")
    void expiration() {
        MembreAnomalieDto m = conforme();
        m.setNbSansDate(1);
        assertEquals(List.of("EXPIRATION"), verdict(m));
    }

    @Test
    @DisplayName("l'activite 199 « A NE PAS UTILISER » vaut secteur non renseigne")
    void secteur() {
        MembreAnomalieDto m = conforme();
        m.setCodActividad("199");
        assertEquals(List.of("SECTEUR"), verdict(m));
        m.setCodActividad(" ");
        assertEquals(List.of("SECTEUR"), verdict(m));
    }

    @Test
    @DisplayName("un telephone guineen fait 9 chiffres : 11 chiffres, 8 chiffres ou vide sont refuses")
    void telephone() {
        MembreAnomalieDto m = conforme();
        m.setTelPrincipal("62077484849");
        assertEquals(List.of("TELEPHONE"), verdict(m));
        m.setTelPrincipal("62333304");
        assertEquals(List.of("TELEPHONE"), verdict(m));
        m.setTelPrincipal(null);
        assertEquals(List.of("TELEPHONE"), verdict(m));
        m.setTelPrincipal("623 169 221");
        assertTrue(verdict(m).isEmpty(), "les espaces ne font pas une anomalie");
    }

    @Test
    @DisplayName("l'age se juge a l'adhesion : 93 ans et plus, ou ne apres son adhesion")
    void age() {
        MembreAnomalieDto m = conforme();
        m.setDateNaissance(LocalDate.of(1933, 1, 2));
        assertEquals(List.of("AGE"), verdict(m), "93 ans : la BI le signale (95400347148)");
        m.setDateNaissance(LocalDate.of(1934, 7, 1));
        assertTrue(verdict(m).isEmpty(), "92 ans : la BI ne le signale pas");
        m.setDateNaissance(LocalDate.of(2027, 12, 31));
        assertEquals(List.of("AGE"), verdict(m), "ne apres son adhesion");
        m.setDateNaissance(null);
        assertEquals(List.of("NAISSANCE"), verdict(m));
    }

    @Test
    @DisplayName("aucune piece : un seul code, pas trois")
    void aucunePiece() {
        MembreAnomalieDto m = conforme();
        m.setNbPieces(0);
        assertEquals(List.of("PIECE"), verdict(m));
    }

    @Test
    @DisplayName("plusieurs defauts sortent dans l'ordre des colonnes de la BI")
    void cumul() {
        MembreAnomalieDto m = conforme();
        m.setDateNaissance(null);
        m.setNbSansNumero(1);
        m.setNbSansDate(1);
        m.setCodProfesion("");
        m.setCodActividad("199");
        assertEquals(List.of("NAISSANCE", "NUMERO_PIECE", "EXPIRATION", "PROFESSION", "SECTEUR"), verdict(m));
    }

    @Test
    @DisplayName("un chiffre dans le nom n'est signale que si le critere est active")
    void nomAvecChiffres() {
        MembreAnomalieDto m = conforme();
        m.setNomCliente("SEKOU 2 CAMARA");
        assertTrue(verdict(m).isEmpty(), "la BI ne le signale pas : inactif par defaut");
        assertEquals(List.of("NOM_CHIFFRES"),
                MembreAnomalieVerdict.anomalies(m, Set.of("NOM_CHIFFRES"), 93));
        m.setNomCliente(" ");
        assertEquals(List.of("NOM"), verdict(m));
    }

    @Test
    @DisplayName("le createur est l'usager du compte le plus ancien ; a defaut celui de la piece ; sinon inconnu")
    void createur() {
        MembreAnomalieDto m = conforme();
        m.setPieceCreeePar("AUTRE402");
        assertEquals("CFANTA128", MembreAnomalieVerdict.createur(m).code());
        assertEquals("COMPTE", MembreAnomalieVerdict.createur(m).source());
        m.setCreePar(null);
        assertEquals("AUTRE402", MembreAnomalieVerdict.createur(m).code());
        assertEquals("PIECE", MembreAnomalieVerdict.createur(m).source());
        m.setPieceCreeePar(" ");
        assertNull(MembreAnomalieVerdict.createur(m).code());
        assertNull(MembreAnomalieVerdict.createur(m).source());
    }

    @Test
    @DisplayName("les codes se lisent en clair dans le courriel")
    void libelles() {
        assertEquals("date d'expiration de la pièce d'identité, secteur d'activité",
                MembreAnomalieVerdict.libelles("EXPIRATION,SECTEUR"));
        assertEquals("", MembreAnomalieVerdict.libelles(null));
    }
}
