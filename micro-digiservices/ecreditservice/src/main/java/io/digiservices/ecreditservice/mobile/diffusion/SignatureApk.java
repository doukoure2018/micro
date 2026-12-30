package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Avec quelle clé un APK est signé : l'empreinte de son certificat, et s'il s'agit de la clé
 * de débogage.
 *
 * <p><b>Pourquoi le serveur regarde cela.</b> Android n'accepte une mise à jour que si elle
 * est signée par la même clé que l'application installée. Le 29/12/2026, l'APK 1.0.0 mis en
 * ligne venait d'une construction locale, signée par la clé « Android Debug » du gabarit React
 * Native ; la 1.1.0, construite par EAS avec la clé du projet, ne pouvait pas s'installer
 * par-dessus. Et cette clé de débogage est publique : n'importe qui peut signer avec elle un
 * APK qui remplace l'application sur un téléphone.</p>
 *
 * <p><b>Ce que cette lecture n'est pas.</b> Elle lit le certificat que l'APK déclare (bloc de
 * signature v2/v3, à défaut la signature JAR v1) ; elle ne revérifie pas la signature elle-même,
 * Android le fait à l'installation. C'est une garde contre l'erreur de fichier, pas contre un
 * administrateur malveillant.</p>
 */
public record SignatureApk(String sha256, String titulaire) {

    private static final int FIN_DU_ZIP = 0x06054b50;
    private static final byte[] MAGIE = "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII);
    private static final int SCHEMA_V2 = 0x7109871a;
    private static final int SCHEMA_V3 = 0xf05368c0;
    private static final long BLOC_MAX = 16L * 1024 * 1024;

    /** La clé de débogage d'Android : son titulaire est toujours « CN=Android Debug ». */
    public boolean deDebogage() {
        return titulaire != null && titulaire.toUpperCase().contains("CN=ANDROID DEBUG");
    }

    public static SignatureApk lire(Path apk) {
        try {
            byte[] certificat = certificatDuBloc(apk);
            if (certificat == null) {
                certificat = certificatJar(apk);
            }
            if (certificat == null) {
                throw new ApiException("Cet APK n'est pas signé : Android refusera de l'installer");
            }
            X509Certificate x509 = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(certificat));
            String empreinte = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(x509.getEncoded()));
            return new SignatureApk(empreinte, x509.getSubjectX500Principal().getName());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("La signature de cet APK est illisible");
        }
    }

    /** Signature v2 ou v3 : un bloc rangé juste avant le répertoire central de l'archive. */
    private static byte[] certificatDuBloc(Path apk) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(apk.toFile(), "r")) {
            long taille = f.length();
            int queue = (int) Math.min(taille, 65_557);
            byte[] fin = new byte[queue];
            f.seek(taille - queue);
            f.readFully(fin);
            ByteBuffer b = ByteBuffer.wrap(fin).order(ByteOrder.LITTLE_ENDIAN);
            long repertoire = -1;
            for (int i = queue - 22; i >= 0; i--) {
                if (b.getInt(i) == FIN_DU_ZIP) {
                    repertoire = b.getInt(i + 16) & 0xFFFFFFFFL;
                    break;
                }
            }
            if (repertoire < 32 || repertoire > taille) {
                return null;
            }
            byte[] pied = new byte[24];
            f.seek(repertoire - 24);
            f.readFully(pied);
            for (int i = 0; i < MAGIE.length; i++) {
                if (pied[8 + i] != MAGIE[i]) {
                    return null;
                }
            }
            long tailleBloc = ByteBuffer.wrap(pied).order(ByteOrder.LITTLE_ENDIAN).getLong(0);
            if (tailleBloc < 32 || tailleBloc > BLOC_MAX || tailleBloc + 8 > repertoire) {
                return null;
            }
            byte[] paires = new byte[(int) (tailleBloc - 24)];
            f.seek(repertoire - tailleBloc);
            f.readFully(paires);
            ByteBuffer p = ByteBuffer.wrap(paires).order(ByteOrder.LITTLE_ENDIAN);
            while (p.remaining() >= 12) {
                long longueur = p.getLong();
                if (longueur < 4 || longueur > p.remaining()) {
                    return null;
                }
                int id = p.getInt();
                int suite = p.position() + (int) longueur - 4;
                if (id == SCHEMA_V2 || id == SCHEMA_V3) {
                    return premierCertificat(p);
                }
                p.position(suite);
            }
            return null;
        }
    }

    /** signataires → premier signataire → données signées → [empreintes][certificats…] → le premier. */
    private static byte[] premierCertificat(ByteBuffer p) {
        p.getInt();                       // longueur de la suite des signataires
        p.getInt();                       // longueur du premier signataire
        p.getInt();                       // longueur de ses données signées
        int empreintes = p.getInt();
        p.position(p.position() + empreintes);
        p.getInt();                       // longueur de la suite des certificats
        byte[] certificat = new byte[p.getInt()];
        p.get(certificat);
        return certificat;
    }

    /** Signature v1 (JAR) : le certificat est dans META-INF, enveloppé en PKCS#7. */
    private static byte[] certificatJar(Path apk) throws Exception {
        try (ZipFile zip = new ZipFile(apk.toFile())) {
            Enumeration<? extends ZipEntry> entrees = zip.entries();
            while (entrees.hasMoreElements()) {
                ZipEntry e = entrees.nextElement();
                String nom = e.getName().toUpperCase();
                if (nom.startsWith("META-INF/") && (nom.endsWith(".RSA") || nom.endsWith(".DSA") || nom.endsWith(".EC"))) {
                    try (InputStream flux = zip.getInputStream(e)) {
                        var certificats = CertificateFactory.getInstance("X.509").generateCertificates(flux);
                        return certificats.isEmpty() ? null
                                : ((X509Certificate) certificats.iterator().next()).getEncoded();
                    }
                }
            }
            return null;
        }
    }
}
