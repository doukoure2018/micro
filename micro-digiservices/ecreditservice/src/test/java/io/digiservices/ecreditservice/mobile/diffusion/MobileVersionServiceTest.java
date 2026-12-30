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
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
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

    // Trois certificats d'essai, créés pour ces tests (clés jetées) : la clé « du projet », une
    // autre clé, et une clé dont le titulaire est « CN=Android Debug » comme celle d'Android.
    private static final String CLE_DU_PROJET = "MIIBZTCCAQygAwIBAgIJAMVuWUmtzFcTMAoGCCqGSM49BAMDMCYxCzAJBgNVBAYTAkdOMRcwFQYDVQQDEw5Fc3NhaSBEaWdpLUNSRzAgFw0yNjEyMzAwNjEzNTlaGA8yMDU2MTIyMjA2MTM1OVowJjELMAkGA1UEBhMCR04xFzAVBgNVBAMTDkVzc2FpIERpZ2ktQ1JHMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEGRlQGy9k5oQsAk/PD3lr9AN+aOihIh+XYkl9SsNxqli2B9Tni7KhmcFQHC0qsEByBg6GG88cHqM6cRHX7xGXFaMhMB8wHQYDVR0OBBYEFJEWB3feEOvdOIn8u6wLdOtz/IkPMAoGCCqGSM49BAMDA0cAMEQCIGGgcpFVpC7XvIlyXSCJNwbfXBU4q4FNwpqqDPZA6jUmAiAbj0efR1yNsvyHVHzMjBZkjqoVIYsRNXYJ3vrWOEPOxQ==";
    private static final String AUTRE_CLE = "MIIBXTCCAQKgAwIBAgIJAMvQi/mku3QlMAoGCCqGSM49BAMDMCExCzAJBgNVBAYTAkdOMRIwEAYDVQQDEwlBdXRyZSBjbGUwIBcNMjYxMjMwMDYxMzU5WhgPMjA1NjEyMjIwNjEzNTlaMCExCzAJBgNVBAYTAkdOMRIwEAYDVQQDEwlBdXRyZSBjbGUwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAASOh5mQFGLaOqA18sbQej43ajQprujZp9YxbdDJEVPkRPFbhlmVFUHo5nlOX6OBePolPw7mGYpqrIeqqE6POAttoyEwHzAdBgNVHQ4EFgQUbygzW577RKOtCu8ilLqFXSQvz2YwCgYIKoZIzj0EAwMDSQAwRgIhALF+w3cjUqoKAd/lSuthX0bp+MA/f0DnhrQyxm5tI331AiEAgnTKaNtTxC8Sh9kfb2HIMEWTrxgbwaR+nVDkOr1D+7Y=";
    private static final String CLE_DE_DEBOGAGE = "MIIBiDCCAS2gAwIBAgIIDAOr6FWLr44wCgYIKoZIzj0EAwMwNzELMAkGA1UEBhMCVVMxEDAOBgNVBAoTB0FuZHJvaWQxFjAUBgNVBAMTDUFuZHJvaWQgRGVidWcwIBcNMjYxMjMwMDYxMzU5WhgPMjA1NjEyMjIwNjEzNTlaMDcxCzAJBgNVBAYTAlVTMRAwDgYDVQQKEwdBbmRyb2lkMRYwFAYDVQQDEw1BbmRyb2lkIERlYnVnMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAELn/W0hWV/PRS9wSELL+lfocG1KT4F4LAlVhpWkRy4yXZpcdM0Dk7FJ0T/+5mgn1t7bAwROJbEhQTqTUZJRrgkqMhMB8wHQYDVR0OBBYEFK7Ly3yjN343f2bixT+ET0hcvVKdMAoGCCqGSM49BAMDA0kAMEYCIQCXMObE0XOh+KsmH5+n8j53udEsS8pJXN3HXaR4pv+sJAIhAJdZT3w3Vdy3DpE+xAo0JTt9wyfoxGC8NzvMrDaRI4kt";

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
        verify(repository).clore(eq(id), manifeste.capture(), sha.capture(), eq(empreinte(CLE_DU_PROJET)));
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
        verify(repository, never()).clore(any(), any(), any(), any());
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
    void laCleDeDebogageEstRefuseeAuDepot() throws Exception {
        byte[] contenu = apk(PAQUET, "1.0.0", 1, CLE_DE_DEBOGAGE);
        Long id = ouvrir(contenu.length);
        service.recevoir(id, 0, new ByteArrayInputStream(contenu));

        ApiException refus = assertThrows(ApiException.class, () -> service.clore(id));

        assertTrue(refus.getMessage().contains("clé de débogage"));
        verify(repository).supprimer(id);
        verify(repository, never()).clore(any(), any(), any(), any());
        assertFalse(Files.exists(service.fichier(id)));
    }

    @Test
    void uneAutreCleQueCelleDeLaVersionEnLigneEstRefusee() throws Exception {
        when(repository.enLigne()).thenReturn(Optional.of(version(7L, "EN_LIGNE", 10, empreinte(CLE_DU_PROJET))));
        byte[] contenu = apk(PAQUET, "1.2.0", 3, AUTRE_CLE);
        Long id = ouvrir(contenu.length);
        service.recevoir(id, 0, new ByteArrayInputStream(contenu));

        ApiException refus = assertThrows(ApiException.class, () -> service.clore(id));

        assertTrue(refus.getMessage().contains("même clé"));
        verify(repository).supprimer(id);
    }

    @Test
    void laMemeCleQueLaVersionEnLigneEstAcceptee() throws Exception {
        // La version en ligne date d'avant la garde : son empreinte est lue dans son fichier, puis gardée.
        when(repository.enLigne()).thenReturn(Optional.of(version(7L, "EN_LIGNE", 10, null)));
        Files.createDirectories(uploads.resolve("mobile-apk"));
        Files.write(service.fichier(7L), apk(PAQUET, "1.1.0", 2));
        byte[] contenu = apk(PAQUET, "1.2.0", 3);
        Long id = ouvrir(contenu.length);
        service.recevoir(id, 0, new ByteArrayInputStream(contenu));

        service.clore(id);

        verify(repository).noterCertificat(7L, empreinte(CLE_DU_PROJET));
        verify(repository).clore(eq(id), any(), any(), eq(empreinte(CLE_DU_PROJET)));
    }

    @Test
    void uneVersionSigneeEnDebogageNeSeMetPasEnLigne() throws Exception {
        when(repository.trouver(7L)).thenReturn(Optional.of(version(7L, "DISPONIBLE", 10)));
        Files.createDirectories(uploads.resolve("mobile-apk"));
        Files.write(service.fichier(7L), apk(PAQUET, "1.0.0", 1, CLE_DE_DEBOGAGE));

        assertThrows(ApiException.class, () -> service.mettreEnLigne(7L, "Admin"));
        verify(repository, never()).mettreEnLigne(any(), any());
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
        return version(id, statut, taille, null);
    }

    private static VersionVue version(Long id, String statut, long taille, String certificat) {
        return new VersionVue(id, statut, null, null, null, null, false, "app.apk", taille, null, 0,
                "Essai", null, null, null, null, null, null, null, certificat);
    }

    private static String empreinte(String certificatBase64) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Base64.getDecoder().decode(certificatBase64)));
    }

    private static ByteArrayInputStream flux(byte[] contenu, int de, int a) {
        return new ByteArrayInputStream(Arrays.copyOfRange(contenu, de, a));
    }

    private static byte[] apk(String paquet, String versionNom, int versionCode) throws Exception {
        return apk(paquet, versionNom, versionCode, CLE_DU_PROJET);
    }

    /**
     * Pose un bloc de signature v2 devant le répertoire central de l'archive, comme le fait
     * l'outil de signature d'Android : seul le certificat y est vrai, ce que le serveur lit.
     */
    private static byte[] signer(byte[] zip, String certificatBase64) {
        byte[] certificat = Base64.getDecoder().decode(certificatBase64);
        ByteBuffer fin = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int finDuZip = zip.length - 22;
        int repertoire = fin.getInt(finDuZip + 16);
        // signataires → signataire → données signées → [empreintes (vides)][certificats]
        int donnees = 4 + 4 + 4 + certificat.length;
        int signataire = 4 + donnees;
        int valeur = 4 + 4 + signataire;
        int taille = 8 + 4 + valeur + 8 + 16;
        ByteBuffer bloc = ByteBuffer.allocate(8 + taille).order(ByteOrder.LITTLE_ENDIAN);
        bloc.putLong(taille);
        bloc.putLong(4 + valeur).putInt(0x7109871a);
        bloc.putInt(4 + signataire).putInt(signataire).putInt(donnees);
        bloc.putInt(0).putInt(4 + certificat.length).putInt(certificat.length).put(certificat);
        bloc.putLong(taille).put("APK Sig Block 42".getBytes(StandardCharsets.US_ASCII));
        ByteBuffer signe = ByteBuffer.allocate(zip.length + bloc.capacity()).order(ByteOrder.LITTLE_ENDIAN);
        signe.put(zip, 0, repertoire).put(bloc.array()).put(zip, repertoire, zip.length - repertoire);
        signe.putInt(finDuZip + bloc.capacity() + 16, repertoire + bloc.capacity());
        return signe.array();
    }

    /** Un APK minimal : un manifeste binaire, un classes.dex, et du remplissage non compressible. */
    private static byte[] apk(String paquet, String versionNom, int versionCode, String cle) throws Exception {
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
        return signer(sortie.toByteArray(), cle);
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
