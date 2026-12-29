package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.DepotOuvert;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le dépôt d'un APK par morceaux : ce qui est écrit sur le disque est exactement ce qui a été
 * envoyé, un morceau rejoué ne s'écrit pas deux fois, et un fichier qui n'est pas
 * l'application Digi-CRG ne laisse rien derrière lui.
 */
class MobileVersionServiceTest {

    private static final String PAQUET = "com.digiservices.digicrg";

    @TempDir
    Path uploads;

    private MobileVersionRepository repository;
    private MobileVersionService service;

    @BeforeEach
    void preparer() {
        repository = mock(MobileVersionRepository.class);
        service = new MobileVersionService(repository);
        ReflectionTestUtils.setField(service, "uploadDir", uploads.toString());
        ReflectionTestUtils.setField(service, "paquetAttendu", PAQUET);
    }

    @Test
    void manifesteLuDansLApk() throws Exception {
        Path apk = uploads.resolve("essai.apk");
        Files.write(apk, apk(PAQUET, "1.4.2", 37));

        ManifesteApk manifeste = ManifesteApk.lire(apk);

        assertEquals(new ManifesteApk(PAQUET, "1.4.2", 37), manifeste);
    }

    @Test
    void unFichierQuiNEstPasUnApkEstRefuse() throws Exception {
        Path faux = uploads.resolve("faux.apk");
        Files.write(faux, "ceci n'est pas une archive".getBytes(StandardCharsets.UTF_8));

        assertThrows(ApiException.class, () -> ManifesteApk.lire(faux));
    }

    @Test
    void depotParMorceauxPuisCloture() throws Exception {
        byte[] contenu = apk(PAQUET, "1.0.0", 1);
        Long id = ouvrir(contenu.length);

        int moitie = contenu.length / 2;
        assertEquals(moitie, service.recevoir(id, 0, flux(contenu, 0, moitie)));
        // Le même morceau renvoyé après une coupure : rien n'est écrit, le serveur dit où il en est.
        assertEquals(moitie, service.recevoir(id, 0, flux(contenu, 0, moitie)));
        assertEquals(contenu.length, service.recevoir(id, moitie, flux(contenu, moitie, contenu.length)));

        service.clore(id);

        assertArrayEquals(contenu, Files.readAllBytes(service.fichier(id)));
        ArgumentCaptor<ManifesteApk> manifeste = ArgumentCaptor.forClass(ManifesteApk.class);
        ArgumentCaptor<String> sha = ArgumentCaptor.forClass(String.class);
        verify(repository).clore(eq(id), manifeste.capture(), sha.capture());
        assertEquals("1.0.0", manifeste.getValue().versionNom());
        assertEquals(MobileVersionService.empreinte(service.fichier(id)), sha.getValue());
        assertEquals(64, sha.getValue().length());
    }

    @Test
    void unMorceauQuiDebordeNEcritRien() throws Exception {
        byte[] contenu = apk(PAQUET, "1.0.0", 1);
        Long id = ouvrir(contenu.length);
        byte[] tropLong = Arrays.copyOf(contenu, contenu.length + 10);

        assertThrows(ApiException.class, () -> service.recevoir(id, 0, new ByteArrayInputStream(tropLong)));

        // Le dépôt reste reprenable depuis le début.
        assertEquals(contenu.length, service.recevoir(id, 0, new ByteArrayInputStream(contenu)));
    }

    @Test
    void unDepotIncompletNeSeClotPas() throws Exception {
        byte[] contenu = apk(PAQUET, "1.0.0", 1);
        Long id = ouvrir(contenu.length);
        service.recevoir(id, 0, flux(contenu, 0, contenu.length - 5));

        assertThrows(ApiException.class, () -> service.clore(id));
        verify(repository, never()).clore(any(), any(), any());
    }

    @Test
    void lApkDUneAutreApplicationEstJete() throws Exception {
        byte[] contenu = apk("io.autre.application", "9.9.9", 99);
        Long id = ouvrir(contenu.length);
        service.recevoir(id, 0, new ByteArrayInputStream(contenu));

        ApiException refus = assertThrows(ApiException.class, () -> service.clore(id));

        assertTrue(refus.getMessage().contains("io.autre.application"));
        verify(repository).supprimer(id);
        assertFalse(Files.exists(service.fichier(id)));
        try (var reste = Files.list(uploads.resolve("mobile-apk"))) {
            assertEquals(0, reste.count());
        }
    }

    @Test
    void laVersionEnLigneNeSeSupprimePas() {
        when(repository.trouver(7L)).thenReturn(Optional.of(version(7L, "EN_LIGNE", 10)));

        assertThrows(ApiException.class, () -> service.supprimer(7L));
        verify(repository, never()).supprimer(7L);
    }

    @Test
    void tailleEtExtensionControleesALOuverture() {
        assertThrows(ApiException.class, () -> service.ouvrir(new DepotOuvert("app.apk", 10L, null, false), "x"));
        assertThrows(ApiException.class, () -> service.ouvrir(new DepotOuvert("app.zip", 50_000_000L, null, false), "x"));
        assertThrows(ApiException.class, () -> service.ouvrir(new DepotOuvert("app.apk", 900_000_000L, null, false), "x"));
    }

    // ------------------------------------------------------------------ l'outillage

    /** Ouvre un dépôt en contournant la taille minimale : les APK d'essai pèsent quelques Ko. */
    private Long ouvrir(long taille) throws Exception {
        Long id = 42L;
        when(repository.ouvrir(any(), anyLong(), any(), anyBoolean(), any())).thenReturn(id);
        when(repository.trouver(id)).thenReturn(Optional.of(version(id, "DEPOT", taille)));
        Files.createDirectories(uploads.resolve("mobile-apk"));
        Files.createFile(uploads.resolve("mobile-apk").resolve(id + ".partiel"));
        return id;
    }

    private static VersionVue version(Long id, String statut, long taille) {
        return new VersionVue(id, statut, null, null, null, null, false, "app.apk", taille, null, 0,
                "Essai", null, null, null, null, null, null, null);
    }

    private static ByteArrayInputStream flux(byte[] contenu, int de, int a) {
        return new ByteArrayInputStream(Arrays.copyOfRange(contenu, de, a));
    }

    /** Un APK minimal : un manifeste binaire, un classes.dex, et du remplissage non compressible. */
    private static byte[] apk(String paquet, String versionNom, int versionCode) throws Exception {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(sortie)) {
            zip.putNextEntry(new ZipEntry("AndroidManifest.xml"));
            zip.write(manifeste(paquet, versionNom, versionCode));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("classes.dex"));
            byte[] remplissage = new byte[20_000];
            new Random(1).nextBytes(remplissage);
            zip.write(remplissage);
            zip.closeEntry();
        }
        return sortie.toByteArray();
    }

    /** Un AXML réduit à l'essentiel : table de chaînes (UTF-16), table de ressources, {@code <manifest>}. */
    private static byte[] manifeste(String paquet, String versionNom, int versionCode) {
        String[] chaines = {"versionCode", "versionName", "package", "manifest", versionNom, paquet};
        ByteArrayOutputStream donnees = new ByteArrayOutputStream();
        int[] decalages = new int[chaines.length];
        for (int i = 0; i < chaines.length; i++) {
            decalages[i] = donnees.size();
            ByteBuffer c = ByteBuffer.allocate(4 + chaines[i].length() * 2).order(ByteOrder.LITTLE_ENDIAN);
            c.putShort((short) chaines[i].length());
            c.put(chaines[i].getBytes(StandardCharsets.UTF_16LE));
            c.putShort((short) 0);
            donnees.writeBytes(c.array());
        }
        while (donnees.size() % 4 != 0) {
            donnees.write(0);
        }
        int tailleChaines = 28 + 4 * chaines.length + donnees.size();
        int tailleRessources = 8 + 4 * 2;
        int tailleBalise = 16 + 20 + 3 * 20;
        ByteBuffer b = ByteBuffer.allocate(8 + tailleChaines + tailleRessources + tailleBalise)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0x0003).putShort((short) 8).putInt(b.capacity());
        // table de chaînes
        b.putShort((short) 0x0001).putShort((short) 28).putInt(tailleChaines);
        b.putInt(chaines.length).putInt(0).putInt(0).putInt(28 + 4 * chaines.length).putInt(0);
        for (int decalage : decalages) {
            b.putInt(decalage);
        }
        b.put(donnees.toByteArray());
        // table de ressources : les deux premières chaînes sont android:versionCode et android:versionName
        b.putShort((short) 0x0180).putShort((short) 8).putInt(tailleRessources);
        b.putInt(0x0101021b).putInt(0x0101021c);
        // <manifest versionCode versionName package>
        b.putShort((short) 0x0102).putShort((short) 16).putInt(tailleBalise);
        b.putInt(1).putInt(-1);                       // ligne, commentaire
        b.putInt(-1).putInt(3);                       // espace de noms, nom (« manifest »)
        b.putShort((short) 20).putShort((short) 20).putShort((short) 3);
        b.putShort((short) 0).putShort((short) 0).putShort((short) 0);
        attribut(b, 0, -1, 0x10, versionCode);        // entier
        attribut(b, 1, 4, 0x03, 4);                   // chaîne
        attribut(b, 2, 5, 0x03, 5);
        return b.array();
    }

    private static void attribut(ByteBuffer b, int nom, int valeurBrute, int type, int donnee) {
        b.putInt(-1).putInt(nom).putInt(valeurBrute);
        b.putShort((short) 8).put((byte) 0).put((byte) type).putInt(donnee);
    }
}
