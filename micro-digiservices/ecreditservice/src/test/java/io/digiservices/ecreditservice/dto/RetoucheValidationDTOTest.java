package io.digiservices.ecreditservice.dto;

import io.digiservices.clients.domain.User;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RetoucheValidationDTOTest {

    private static RetoucheValidationDTO.ChampRetouche champ(String champ, String libelle) {
        return RetoucheValidationDTO.ChampRetouche.builder().champ(champ).libelle(libelle)
                .valeurAgent("a").valeurValideur("b").build();
    }

    @Test
    void leMotifNommeLeValideurEtLesChamps() {
        User valideur = new User();
        valideur.setFirstName("Aboubacar");
        valideur.setLastName("CAMARA");
        RetoucheValidationDTO r = RetoucheValidationDTO.builder()
                .champs(List.of(champ("fecVencim", "Date d'Expiration"), champ("typePiece", "Type de Pièce")))
                .build();
        assertEquals("Correction validée et appliquée dans le système SAF après retouche de 2 champs par "
                + "Aboubacar CAMARA : Date d'Expiration, Type de Pièce", r.libelleMotif(valideur));
    }

    @Test
    void unSeulChampSansLibelleNiValideur() {
        RetoucheValidationDTO r = RetoucheValidationDTO.builder()
                .champs(List.of(champ("numId", null)))
                .build();
        assertEquals("Correction validée et appliquée dans le système SAF après retouche de 1 champ par "
                + "le valideur : numId", r.libelleMotif(null));
    }
}
