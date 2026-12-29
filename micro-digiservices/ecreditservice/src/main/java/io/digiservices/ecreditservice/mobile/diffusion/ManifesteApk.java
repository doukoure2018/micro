package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Ce qu'un APK dit de lui-même : son paquet, son numéro et son code de version.
 *
 * <p>Ces trois valeurs ne sont jamais saisies par l'administrateur. Elles sont lues dans
 * {@code AndroidManifest.xml}, qui est dans l'APK sous sa forme binaire (AXML) : une table de
 * chaînes, une table d'identifiants de ressources, puis les balises. On ne lit que la première
 * balise, {@code <manifest>}. Deux bénéfices : la page de téléchargement affiche ce qui
 * s'installe réellement, et un fichier qui n'est pas l'application Digi-CRG est refusé — un
 * autre APK traîne vite sur le même poste.</p>
 */
public record ManifesteApk(String paquet, String versionNom, int versionCode) {

    private static final int CHAINES = 0x0001;
    private static final int RESSOURCES = 0x0180;
    private static final int BALISE_OUVRANTE = 0x0102;
    private static final int ATTR_VERSION_CODE = 0x0101021b;
    private static final int ATTR_VERSION_NOM = 0x0101021c;
    private static final int TYPE_CHAINE = 0x03;
    /** Un manifeste pèse quelques dizaines de Ko ; au-delà, ce n'est pas un manifeste. */
    private static final int TAILLE_MAX = 4 * 1024 * 1024;

    /** Ouvre l'APK et lit son manifeste. Refuse tout ce qui n'est pas un APK Android lisible. */
    public static ManifesteApk lire(Path apk) {
        try (ZipFile zip = new ZipFile(apk.toFile())) {
            ZipEntry entree = zip.getEntry("AndroidManifest.xml");
            if (entree == null || zip.getEntry("classes.dex") == null) {
                throw new ApiException("Ce fichier n'est pas une application Android (APK)");
            }
            if (entree.getSize() > TAILLE_MAX) {
                throw new ApiException("Le manifeste de cet APK est illisible");
            }
            try (InputStream flux = zip.getInputStream(entree)) {
                return decoder(flux.readNBytes(TAILLE_MAX));
            }
        } catch (IOException e) {
            throw new ApiException("Ce fichier n'est pas une application Android (APK) lisible");
        }
    }

    static ManifesteApk decoder(byte[] axml) {
        try {
            ByteBuffer b = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN);
            String[] chaines = new String[0];
            int[] ressources = new int[0];
            int position = 8; // en-tête du fichier : type, taille d'en-tête, taille totale
            while (position + 8 <= axml.length) {
                int type = b.getShort(position) & 0xFFFF;
                int enTete = b.getShort(position + 2) & 0xFFFF;
                int taille = b.getInt(position + 4);
                if (taille < 8 || position + taille > axml.length) {
                    break;
                }
                if (type == CHAINES) {
                    chaines = lireChaines(b, position);
                } else if (type == RESSOURCES) {
                    ressources = new int[(taille - enTete) / 4];
                    for (int i = 0; i < ressources.length; i++) {
                        ressources[i] = b.getInt(position + enTete + 4 * i);
                    }
                } else if (type == BALISE_OUVRANTE) {
                    return lireManifeste(b, position + enTete, chaines, ressources);
                }
                position += taille;
            }
        } catch (RuntimeException e) {
            // tombe sur le refus commun ci-dessous : un manifeste tronqué ou exotique
        }
        throw new ApiException("Le manifeste de cet APK est illisible");
    }

    /** La première balise ouvrante d'un manifeste est toujours {@code <manifest>}. */
    private static ManifesteApk lireManifeste(ByteBuffer b, int corps, String[] chaines, int[] ressources) {
        int debutAttributs = b.getShort(corps + 8) & 0xFFFF;
        int tailleAttribut = b.getShort(corps + 10) & 0xFFFF;
        int nombre = b.getShort(corps + 12) & 0xFFFF;
        String paquet = null;
        String versionNom = null;
        Integer versionCode = null;
        for (int i = 0; i < nombre; i++) {
            int a = corps + debutAttributs + i * tailleAttribut;
            int nom = b.getInt(a + 4);
            int valeurBrute = b.getInt(a + 8);
            int typeValeur = b.get(a + 15) & 0xFF;
            int donnee = b.getInt(a + 16);
            int ressource = nom >= 0 && nom < ressources.length ? ressources[nom] : 0;
            if (ressource == ATTR_VERSION_CODE) {
                versionCode = donnee;
            } else if (ressource == ATTR_VERSION_NOM) {
                versionNom = typeValeur == TYPE_CHAINE ? chaines[donnee] : chaines[valeurBrute];
            } else if (ressource == 0 && nom >= 0 && nom < chaines.length && "package".equals(chaines[nom])) {
                paquet = typeValeur == TYPE_CHAINE ? chaines[donnee] : chaines[valeurBrute];
            }
        }
        if (paquet == null || versionNom == null || versionCode == null) {
            throw new ApiException("Le manifeste de cet APK ne porte ni paquet ni version");
        }
        return new ManifesteApk(paquet, versionNom, versionCode);
    }

    private static String[] lireChaines(ByteBuffer b, int debut) {
        int nombre = b.getInt(debut + 8);
        boolean utf8 = (b.getInt(debut + 16) & 0x100) != 0;
        int debutDonnees = debut + b.getInt(debut + 20);
        String[] chaines = new String[nombre];
        for (int i = 0; i < nombre; i++) {
            int p = debutDonnees + b.getInt(debut + 28 + 4 * i);
            if (utf8) {
                // deux longueurs à taille variable : en caractères, puis en octets
                p += (b.get(p) & 0x80) != 0 ? 2 : 1;
                int octets = b.get(p) & 0xFF;
                if ((octets & 0x80) != 0) {
                    octets = ((octets & 0x7F) << 8) | (b.get(p + 1) & 0xFF);
                    p += 2;
                } else {
                    p += 1;
                }
                chaines[i] = new String(b.array(), p, octets, StandardCharsets.UTF_8);
            } else {
                int caracteres = b.getShort(p) & 0xFFFF;
                p += 2;
                if ((caracteres & 0x8000) != 0) {
                    caracteres = ((caracteres & 0x7FFF) << 16) | (b.getShort(p) & 0xFFFF);
                    p += 2;
                }
                chaines[i] = new String(b.array(), p, caracteres * 2, StandardCharsets.UTF_16LE);
            }
        }
        return chaines;
    }
}
