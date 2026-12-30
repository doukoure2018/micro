package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.DepotOuvert;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Retouche;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionPublique;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * La diffusion de l'application mobile : déposer un APK, le mettre en ligne, le servir.
 *
 * <p><b>Le dépôt se fait par morceaux.</b> Un APK pèse plusieurs dizaines de Mo, et rien sur le
 * chemin n'accepte une requête de cette taille (20 Mo côté service, moins encore au reverse
 * proxy). Plutôt que de relever une limite commune à toute la plateforme pour un seul écran,
 * l'administrateur envoie des morceaux de quelques Mo, à la suite, dans un fichier partiel ;
 * la clôture vérifie la taille annoncée, lit le manifeste et calcule l'empreinte. Un morceau
 * rejoué après une coupure ne s'écrit pas deux fois : le serveur répond où il en est.</p>
 *
 * <p><b>Ces fichiers ne passent pas par {@code FileStorageService.alleger}.</b> La règle
 * d'allègement (V160) concerne les photos et les PDF des dossiers ; un APK est signé, le
 * moindre octet changé le rend inutilisable. Il vit dans son propre sous-dossier.</p>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MobileVersionService {

    /** Au-delà, un morceau est refusé : la limite protège la mémoire du proxy, pas le disque. */
    static final long MORCEAU_MAX = 8L * 1024 * 1024;
    static final long TAILLE_MIN = 1024L * 1024;
    static final long TAILLE_MAX = 200L * 1024 * 1024;

    private final MobileVersionRepository repository;

    @Value("${file.upload-dir:C:/Users/DELL/IdeaProjects/micro/uploads}")
    private String uploadDir;

    /** Le seul paquet que la plateforme accepte de diffuser. */
    @Value("${mobile.diffusion.paquet:com.digiservices.digicrg}")
    private String paquetAttendu;

    // ------------------------------------------------------------------ la lecture

    public List<VersionVue> lister() {
        return repository.lister();
    }

    /** La version servie au public, s'il y en a une ET que son fichier est bien là. */
    public Optional<VersionVue> enLigne() {
        return repository.enLigne().filter(v -> Files.isRegularFile(fichier(v.id())));
    }

    public Optional<VersionPublique> publique() {
        Integer minimum = repository.codeMinimum().orElse(null);
        return enLigne().map(v -> new VersionPublique(v.versionNom(), v.versionCode(), v.notes(),
                v.obligatoire(), v.taille(), v.sha256(), v.miseEnLigneAt(), minimum));
    }

    public Path fichier(Long id) {
        return dossier().resolve(id + ".apk");
    }

    public void compterTelechargement(Long id) {
        repository.compterTelechargement(id);
    }

    // ------------------------------------------------------------------ le dépôt

    /** Ouvre un dépôt et rend son identifiant ; le fichier suit par {@link #recevoir}. */
    public synchronized Long ouvrir(DepotOuvert depot, String par) {
        if (depot == null || depot.taille() == null) {
            throw new ApiException("La taille du fichier est obligatoire");
        }
        if (depot.taille() < TAILLE_MIN || depot.taille() > TAILLE_MAX) {
            throw new ApiException("Un APK pèse entre 1 Mo et 200 Mo : ce fichier n'en est pas un");
        }
        String nom = depot.nomFichier() == null ? "" : depot.nomFichier().strip();
        if (!nom.toLowerCase().endsWith(".apk")) {
            throw new ApiException("Le fichier attendu est un APK (extension .apk)");
        }
        jeterLesDepotsAbandonnes();
        Long id = repository.ouvrir(nom.length() > 200 ? nom.substring(nom.length() - 200) : nom,
                depot.taille(), propre(depot.notes()), Boolean.TRUE.equals(depot.obligatoire()), par);
        try {
            Files.createDirectories(dossier());
            Files.deleteIfExists(partiel(id));
            Files.createFile(partiel(id));
        } catch (IOException e) {
            repository.supprimer(id);
            throw new ApiException("Le dossier de dépôt est inaccessible sur le serveur");
        }
        return id;
    }

    /**
     * Ajoute un morceau au bout du fichier partiel et rend le nombre d'octets reçus en tout.
     * Si {@code position} n'est pas le bout du fichier, rien n'est écrit : la réponse dit où
     * reprendre. C'est ce qui rend sans danger le renvoi d'un morceau après une coupure.
     */
    public synchronized long recevoir(Long id, long position, InputStream morceau) {
        VersionVue version = enDepot(id);
        Path partiel = partiel(id);
        try {
            long recu = Files.size(partiel);
            if (position != recu) {
                return recu;
            }
            long place = Math.min(MORCEAU_MAX, version.taille() - recu);
            try (OutputStream sortie = Files.newOutputStream(partiel, StandardOpenOption.APPEND)) {
                byte[] tampon = new byte[64 * 1024];
                long ecrit = 0;
                int lu;
                while ((lu = morceau.read(tampon)) > 0) {
                    ecrit += lu;
                    if (ecrit > place) {
                        break;
                    }
                    sortie.write(tampon, 0, lu);
                }
                if (ecrit > place) {
                    // Le morceau déborde : on revient à l'état d'avant, le dépôt reste reprenable.
                    sortie.close();
                    try (var canal = Files.newByteChannel(partiel, StandardOpenOption.WRITE)) {
                        canal.truncate(recu);
                    }
                    throw new ApiException("Morceau trop gros, ou fichier plus long que la taille annoncée");
                }
            }
            return Files.size(partiel);
        } catch (IOException e) {
            log.error("Dépôt de l'APK {} : écriture impossible", id, e);
            throw new ApiException("Écriture impossible sur le serveur : le dépôt est à reprendre");
        }
    }

    /**
     * Clôt le dépôt : taille vérifiée, manifeste lu, empreinte calculée. Un fichier refusé est
     * jeté avec sa ligne — il ne reste rien d'un dépôt qui n'est pas l'application.
     */
    public synchronized VersionVue clore(Long id) {
        VersionVue version = enDepot(id);
        Path partiel = partiel(id);
        try {
            long recu = Files.size(partiel);
            if (recu != version.taille()) {
                throw new ApiException("Fichier incomplet : " + recu + " octets reçus sur " + version.taille());
            }
            ManifesteApk manifeste;
            SignatureApk signature;
            try {
                manifeste = ManifesteApk.lire(partiel);
                if (!paquetAttendu.equals(manifeste.paquet())) {
                    throw new ApiException("Cet APK n'est pas l'application Digi-CRG (paquet « "
                            + manifeste.paquet() + " »)");
                }
                signature = SignatureApk.lire(partiel);
                exigerUneCleDeDiffusion(signature);
            } catch (ApiException refus) {
                jeter(id);
                throw refus;
            }
            String sha256 = empreinte(partiel);
            Files.move(partiel, fichier(id), StandardCopyOption.REPLACE_EXISTING);
            repository.clore(id, manifeste, sha256, signature.sha256());
            log.info("APK déposé : version {} (code {}), {} octets, sha256 {}",
                    manifeste.versionNom(), manifeste.versionCode(), recu, sha256);
            return repository.trouver(id).orElseThrow();
        } catch (IOException e) {
            log.error("Dépôt de l'APK {} : clôture impossible", id, e);
            throw new ApiException("Clôture du dépôt impossible sur le serveur");
        }
    }

    // ------------------------------------------------------------------ la mise en ligne

    /** Met cette version en ligne à la place de celle qui y était. C'est aussi le retour en arrière. */
    @Transactional
    public VersionVue mettreEnLigne(Long id, String par) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Version introuvable"));
        if ("DEPOT".equals(version.statut()) || !Files.isRegularFile(fichier(id))) {
            throw new ApiException("Le fichier de cette version n'est pas sur le serveur");
        }
        // Une version deposee avant la garde (V249) repasse par elle au moment d'etre servie.
        if (SignatureApk.lire(fichier(id)).deDebogage()) {
            throw new ApiException(REFUS_DEBOGAGE);
        }
        repository.horsLigne();
        repository.mettreEnLigne(id, par);
        log.info("Application mobile : version {} (code {}) mise en ligne par {}",
                version.versionNom(), version.versionCode(), par);
        return repository.trouver(id).orElseThrow();
    }

    /** Retire la version servie : la page publique annonce alors qu'aucune version n'est disponible. */
    public void retirer(Long id) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Version introuvable"));
        if (!"EN_LIGNE".equals(version.statut())) {
            throw new ApiException("Cette version n'est pas en ligne");
        }
        repository.horsLigne();
    }

    public VersionVue retoucher(Long id, Retouche retouche) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Version introuvable"));
        repository.retoucher(id, propre(retouche.notes()),
                retouche.obligatoire() == null ? version.obligatoire() : retouche.obligatoire());
        return repository.trouver(id).orElseThrow();
    }

    /** Supprime une version et son fichier. Jamais celle qui est en ligne : on la retire d'abord. */
    public synchronized void supprimer(Long id) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Version introuvable"));
        if ("EN_LIGNE".equals(version.statut())) {
            throw new ApiException("Cette version est en ligne : retirez-la ou mettez-en une autre en ligne d'abord");
        }
        jeter(id);
    }

    // ------------------------------------------------------------------ la clé de signature

    static final String REFUS_DEBOGAGE = "Cet APK est signé avec la clé de débogage d'Android : il vient d'une "
            + "construction locale. Cette clé est publique, et il ne pourra pas être remplacé par une version "
            + "signée avec la clé du projet. Construisez l'APK par EAS (profil recette).";

    /**
     * Deux refus. La clé de débogage, toujours. Et une clé différente de celle de la version en
     * ligne : les téléphones qui ont celle-ci ne pourraient pas installer celui-là par-dessus,
     * il faudrait désinstaller et perdre les saisies non transmises. Si le changement de clé
     * est voulu, on retire d'abord la version en ligne : sans version servie, plus de
     * comparaison.
     */
    private void exigerUneCleDeDiffusion(SignatureApk signature) {
        if (signature.deDebogage()) {
            throw new ApiException(REFUS_DEBOGAGE);
        }
        String enLigne = repository.enLigne().map(this::certificatDe).orElse(null);
        if (enLigne != null && !enLigne.equals(signature.sha256())) {
            throw new ApiException("Cet APK n'est pas signé avec la même clé que la version en ligne : les agents "
                    + "ne pourraient pas l'installer par-dessus. Construisez-le par EAS avec la clé du projet ; si le "
                    + "changement de clé est voulu, retirez d'abord la version en ligne.");
        }
    }

    /** L'empreinte gardée en base, ou lue dans le fichier pour une version d'avant la V249. */
    private String certificatDe(VersionVue version) {
        if (version.certificatSha256() != null) {
            return version.certificatSha256();
        }
        if (!Files.isRegularFile(fichier(version.id()))) {
            return null;
        }
        try {
            String empreinte = SignatureApk.lire(fichier(version.id())).sha256();
            repository.noterCertificat(version.id(), empreinte);
            return empreinte;
        } catch (ApiException illisible) {
            return null;
        }
    }

    // ------------------------------------------------------------------ l'intendance

    private VersionVue enDepot(Long id) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Dépôt introuvable : il est à recommencer"));
        if (!"DEPOT".equals(version.statut()) || !Files.isRegularFile(partiel(id))) {
            throw new ApiException("Ce dépôt est déjà clos");
        }
        return version;
    }

    private void jeterLesDepotsAbandonnes() {
        for (Long id : repository.depotsAbandonnes()) {
            jeter(id);
        }
    }

    private void jeter(Long id) {
        try {
            Files.deleteIfExists(partiel(id));
            Files.deleteIfExists(fichier(id));
        } catch (IOException e) {
            log.warn("APK {} : fichier non supprimé ({})", id, e.getMessage());
        }
        repository.supprimer(id);
    }

    private Path dossier() {
        return Paths.get(uploadDir).toAbsolutePath().normalize().resolve("mobile-apk");
    }

    private Path partiel(Long id) {
        return dossier().resolve(id + ".partiel");
    }

    private static String propre(String texte) {
        return texte == null || texte.isBlank() ? null : texte.strip();
    }

    static String empreinte(Path fichier) throws IOException {
        try (InputStream flux = Files.newInputStream(fichier)) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] tampon = new byte[1024 * 1024];
            int lu;
            while ((lu = flux.read(tampon)) > 0) {
                sha.update(tampon, 0, lu);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
