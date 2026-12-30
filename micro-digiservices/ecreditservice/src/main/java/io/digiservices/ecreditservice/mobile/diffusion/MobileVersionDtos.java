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
            OffsetDateTime miseEnLigneAt,
            OffsetDateTime annonceAt,
            String annoncePar,
            Integer annonceNotifications,
            Integer annonceSms,
            String certificatSha256) {
    }

    /** Ce que la page publique affiche : rien qui nomme une personne. */
    public record VersionPublique(
            String versionNom,
            Integer versionCode,
            String notes,
            boolean obligatoire,
            long taille,
            String sha256,
            OffsetDateTime miseEnLigneAt,
            Integer codeMinimum) {
    }

    /** Ouverture d'un dépôt : le fichier suit, morceau par morceau. */
    public record DepotOuvert(String nomFichier, Long taille, String notes, Boolean obligatoire) {
    }

    /** Ce que le téléphone dit de lui à chaque ouverture : la version réellement installée. */
    public record InstallationDeclaree(String versionNom, Integer versionCode, String plateforme, String modele,
                                       OffsetDateTime contenuAt) {
    }

    /**
     * Un compte dans le parc. {@code etat} : A_JOUR, A_METTRE_A_JOUR, BLOQUEE (sous la version
     * minimale exigée) ou NON_INSTALLEE (agent de crédit actif qui n'a jamais ouvert l'application).
     * {@code versionCode} vide avec une version nommée = application d'avant le suivi du parc.
     * {@code contenuAt} : la date du code qui tourne, APK ou dernière mise à jour à chaud (V248).
     */
    public record LigneDuParc(
            Long userId,
            String nom,
            String role,
            String pointVente,
            String telephone,
            String versionNom,
            Integer versionCode,
            String modele,
            OffsetDateTime dernierContactAt,
            OffsetDateTime contenuAt,
            String etat) {
    }

    /** Le parc entier, avec ce qui sert à le lire : la version en ligne et le minimum exigé. */
    public record Parc(Integer codeEnLigne, Integer codeMinimum, int aJour, int aMettreAJour,
                       int bloquees, int nonInstallees, java.util.List<LigneDuParc> lignes) {
    }

    /** Qui recevrait l'annonce d'une version, et ce qui est parti. */
    public record Annonce(int notifications, int sms) {
    }

    /** {@code sms} : envoyer aussi un SMS aux agents de crédit qui ne sont pas à jour. */
    public record AnnonceDemandee(Boolean sms) {
    }

    /** Retouche de ce que les agents lisent, sans redéposer le fichier. */
    public record Retouche(String notes, Boolean obligatoire) {
    }
}
