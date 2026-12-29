package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Annonce;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.InstallationDeclaree;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.LigneDuParc;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Parc;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.service.SmsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Le parc des téléphones et l'annonce d'une version (V247).
 *
 * <p><b>L'état d'un compte se lit contre deux nombres</b> : le code de la version en ligne, et
 * le minimum exigé (le plus grand code « obligatoire » mis en ligne). En dessous du minimum,
 * l'application se bloque d'elle-même à l'ouverture ; entre les deux, elle propose la mise à
 * jour. Une application sans code connu date d'avant ce suivi : elle est à mettre à jour, et
 * elle ne peut pas se bloquer puisqu'elle ne sait pas poser la question.</p>
 *
 * <p><b>L'annonce ne part qu'à ceux qui en ont besoin.</b> La notification va aux comptes qui
 * ont l'application sans être à jour ; le SMS, en option, aux agents de crédit dans le même
 * cas ou qui ne l'ont pas installée. Pas de courriel : la boîte d'envoi de la plateforme
 * plafonne à quelques dizaines de messages par jour, et trois cents annonces priveraient le
 * réseau de ses alertes du lendemain.</p>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class MobileParcService {

    static final String A_JOUR = "A_JOUR";
    static final String A_METTRE_A_JOUR = "A_METTRE_A_JOUR";
    static final String BLOQUEE = "BLOQUEE";
    static final String NON_INSTALLEE = "NON_INSTALLEE";

    private final MobileVersionRepository repository;
    private final NotificationMobileService notifications;
    private final SmsService sms;

    /** L'adresse donnée aux agents, sans « https:// » : elle se tape et se dicte. */
    @Value("${mobile.diffusion.page:digi-creditrural-io.com/application-mobile}")
    private String page;

    /** Le téléphone dit ce qu'il a d'installé. Une déclaration sans code n'apprend rien : ignorée. */
    public void declarer(Long userId, InstallationDeclaree installation) {
        if (userId == null || installation == null || installation.versionCode() == null) {
            return;
        }
        repository.declarerInstallation(userId, installation);
    }

    public Parc parc() {
        Integer enLigne = repository.enLigne().map(VersionVue::versionCode).orElse(null);
        Integer minimum = repository.codeMinimum().orElse(null);
        List<LigneDuParc> lignes = new ArrayList<>();
        int aJour = 0, aMettreAJour = 0, bloquees = 0, nonInstallees = 0;
        for (Map<String, Object> l : repository.parc()) {
            Integer code = l.get("version_code") instanceof Number n ? n.intValue() : null;
            boolean installee = Boolean.TRUE.equals(l.get("installee"));
            String etat = etat(installee, code, enLigne, minimum);
            switch (etat) {
                case A_JOUR -> aJour++;
                case BLOQUEE -> bloquees++;
                case NON_INSTALLEE -> nonInstallees++;
                default -> aMettreAJour++;
            }
            lignes.add(new LigneDuParc(
                    l.get("user_id") instanceof Number n ? n.longValue() : null,
                    (String) l.get("nom"), (String) l.get("role"), (String) l.get("point_vente"),
                    (String) l.get("phone"), (String) l.get("version_nom"), code, (String) l.get("modele"),
                    instant(l.get("dernier_contact_at")), instant(l.get("contenu_at")), etat));
        }
        return new Parc(enLigne, minimum, aJour, aMettreAJour, bloquees, nonInstallees, lignes);
    }

    static String etat(boolean installee, Integer code, Integer enLigne, Integer minimum) {
        if (!installee) {
            return NON_INSTALLEE;
        }
        if (code == null) {
            return A_METTRE_A_JOUR;
        }
        if (minimum != null && code < minimum) {
            return BLOQUEE;
        }
        return enLigne != null && code < enLigne ? A_METTRE_A_JOUR : A_JOUR;
    }

    /**
     * Annonce la version en ligne. La notification est rangée dans le centre de notifications
     * de chaque compte puis poussée ; les SMS partent en arrière-plan, l'écran n'attend pas
     * trois cents appels à l'opérateur.
     */
    public Annonce annoncer(Long id, boolean avecSms, String par) {
        VersionVue version = repository.trouver(id)
                .orElseThrow(() -> new ApiException("Version introuvable"));
        if (!"EN_LIGNE".equals(version.statut())) {
            throw new ApiException("Seule la version en ligne s'annonce : mettez-la en ligne d'abord");
        }
        List<LigneDuParc> enRetard = parc().lignes().stream()
                .filter(l -> !A_JOUR.equals(l.etat())).toList();

        String corps = "La version " + version.versionNom() + " de Digi-CRG est disponible. Pour l'installer, ouvrez "
                + page + " dans le navigateur du telephone.";
        List<APublier> aNotifier = enRetard.stream()
                .filter(l -> !NON_INSTALLEE.equals(l.etat()))
                .map(l -> APublier.de(l.userId(), "APPLICATION", "Nouvelle version de l'application", corps, "application"))
                .toList();
        int notifiees = notifications.publier(aNotifier);

        List<String> numeros = !avecSms ? List.of() : enRetard.stream()
                .filter(l -> "AGENT_CREDIT".equals(l.role()))
                .map(LigneDuParc::telephone)
                .filter(t -> t != null && !t.isBlank())
                .map(String::strip).distinct().toList();
        if (!numeros.isEmpty()) {
            String message = "DIGI-CRG : la version " + version.versionNom()
                    + " de l'application mobile est disponible. Installez-la depuis " + page;
            Thread.ofVirtual().name("annonce-apk-sms").start(() -> envoyerLesSms(numeros, message));
        }
        repository.tracerAnnonce(id, par, notifiees, numeros.size());
        log.info("Application mobile : version {} annoncee par {} ({} notification(s), {} SMS)",
                version.versionNom(), par, notifiees, numeros.size());
        return new Annonce(notifiees, numeros.size());
    }

    private void envoyerLesSms(List<String> numeros, String message) {
        int partis = 0;
        for (String numero : numeros) {
            try {
                if (sms.send(numero, message).success()) {
                    partis++;
                }
            } catch (Exception e) {
                log.warn("Annonce de l'application : SMS non parti ({})", e.getMessage());
            }
        }
        log.info("Annonce de l'application : {} SMS partis sur {}", partis, numeros.size());
    }

    private static OffsetDateTime instant(Object valeur) {
        if (valeur instanceof OffsetDateTime o) {
            return o;
        }
        if (valeur instanceof java.sql.Timestamp t) {
            return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        return null;
    }
}
