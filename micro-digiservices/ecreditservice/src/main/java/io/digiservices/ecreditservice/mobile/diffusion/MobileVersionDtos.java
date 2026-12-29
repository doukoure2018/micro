package io.digiservices.ecreditservice.mobile.diffusion;

import java.time.OffsetDateTime;

/** Ce que la diffusion de l'application mobile échange avec les écrans. */
public final class MobileVersionDtos {

    private MobileVersionDtos() {
    }

    /** Une version déposée, telle que l'administrateur la voit. */
    public record VersionVue(
            Long id,
            String statut,
            String versionNom,
            Integer versionCode,
            String paquet,
            String notes,
            boolean obligatoire,
            String nomFichier,
            long taille,
            String sha256,
            int telechargements,
            String deposePar,
            OffsetDateTime deposeAt,
            String miseEnLignePar,
            OffsetDateTime miseEnLigneAt) {
    }

    /** Ce que la page publique affiche : rien qui nomme une personne. */
    public record VersionPublique(
            String versionNom,
            Integer versionCode,
            String notes,
            boolean obligatoire,
            long taille,
            String sha256,
            OffsetDateTime miseEnLigneAt) {
    }

    /** Ouverture d'un dépôt : le fichier suit, morceau par morceau. */
    public record DepotOuvert(String nomFichier, Long taille, String notes, Boolean obligatoire) {
    }

    /** Retouche de ce que les agents lisent, sans redéposer le fichier. */
    public record Retouche(String notes, Boolean obligatoire) {
    }
}
