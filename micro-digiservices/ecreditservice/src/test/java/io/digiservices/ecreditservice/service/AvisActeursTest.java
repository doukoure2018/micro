package io.digiservices.ecreditservice.service;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.service.AvisActeursService.Niveau;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Les avis du circuit de credit : qui peut signer a chaque niveau, et a qui un ancien avis,
 * signe d'un simple nom, est attribue.
 *
 * <p>Ce qui est protege ici : un agent ne valide pas a la place du DA ; un DA ne signe pas
 * pour une autre agence, un DR pour une autre delegation ; un MANAGER hors DE ne signe pas
 * pour la DE ; un avis vide est refuse ; et deux homonymes ne recoivent jamais le contact
 * de l'autre.</p>
 */
class AvisActeursTest {

    @Test
    @DisplayName("chaque niveau signe avec son role, dans son perimetre")
    void droitDeSigner() {
        assertNull(AvisActeursService.refus(Niveau.DA, "DA", "DE", 20L, 2L, 20L, 2L));
        assertNull(AvisActeursService.refus(Niveau.DA, "RA", null, 20L, 2L, 20L, 2L), "le RA tient l'agence comme le DA");
        assertNotNull(AvisActeursService.refus(Niveau.DA, "AGENT_CREDIT", "DE", 20L, 2L, 20L, 2L), "un agent ne valide pas pour le DA");
        assertNotNull(AvisActeursService.refus(Niveau.DA, "DA", "DE", 21L, 2L, 20L, 2L), "autre agence");
        assertNotNull(AvisActeursService.refus(Niveau.DA, "DA", "DE", null, 2L, 20L, 2L), "DA sans agence");
        assertNull(AvisActeursService.refus(Niveau.DR, "DR", "DE", null, 2L, 20L, 2L));
        assertNotNull(AvisActeursService.refus(Niveau.DR, "DR", "DE", null, 3L, 20L, 2L), "autre delegation");
        assertNotNull(AvisActeursService.refus(Niveau.DR, "DA", "DE", 20L, 2L, 20L, 2L), "un DA ne valide pas pour le DR");
        assertNull(AvisActeursService.refus(Niveau.DE, "MANAGER", "DE", null, null, 20L, 2L));
        assertNotNull(AvisActeursService.refus(Niveau.DE, "MANAGER", "DSIG", null, null, 20L, 2L), "MANAGER hors DE");
        assertNotNull(AvisActeursService.refus(Niveau.DE, "DR", "DE", null, 2L, 20L, 2L));
        assertNull(AvisActeursService.refus(Niveau.DG, "DG", "DE", null, null, 20L, 2L));
        assertNotNull(AvisActeursService.refus(Niveau.DG, "MANAGER", "DE", null, null, 20L, 2L), "le DE ne vise pas pour le DG");
        assertNotNull(AvisActeursService.refus(Niveau.DG, null, null, null, null, 20L, 2L));
    }

    @Test
    @DisplayName("un avis de validation vide ou trop court est refuse par le serveur")
    void avisObligatoire() {
        assertThrows(ApiException.class, () -> AvisActeursService.exigerAvis(null));
        assertThrows(ApiException.class, () -> AvisActeursService.exigerAvis("   ok    "));
        assertDoesNotThrow(() -> AvisActeursService.exigerAvis("Avis favorable au vu des ratios"));
    }

    private static Map<String, Object> compte(long id, String roles, Long agence, Long delegation, boolean actif) {
        return Map.of("user_id", id, "roles", roles, "agence_id", agence == null ? -1L : agence,
                "delegation_id", delegation == null ? -1L : delegation, "actif", actif);
    }

    @Test
    @DisplayName("deux homonymes : le role puis le perimetre departagent, sinon personne")
    void homonymes() {
        var da = compte(1, "DA", 20L, 2L, true);
        var personnel = compte(2, "USER", 99L, 9L, false);
        assertSame(da, AvisActeursService.departager(List.of(personnel, da), Niveau.DA, 20L, 2L), "le compte DA l'emporte");

        var daAilleurs = compte(3, "DA", 21L, 2L, true);
        assertSame(da, AvisActeursService.departager(List.of(daAilleurs, da), Niveau.DA, 20L, 2L), "le DA de l'agence du dossier");

        var jumeau = compte(4, "DA", 20L, 2L, true);
        assertNull(AvisActeursService.departager(List.of(da, jumeau), Niveau.DA, 20L, 2L), "indepartageables : aucun contact");

        var ancien = compte(5, "USER", 99L, 9L, false);
        assertSame(ancien, AvisActeursService.departager(List.of(ancien), Niveau.DA, 20L, 2L),
                "un seul compte porte ce nom : c'est lui, meme s'il a change de role depuis");
        assertNull(AvisActeursService.departager(List.of(), Niveau.DR, 20L, 2L));
    }
}
