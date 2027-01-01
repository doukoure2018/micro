package io.digiservices.ecreditservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Frein sur les adresses publiques de calcul : tant d'appels par minute et par adresse, et un
 * total toutes adresses confondues, parce que l'adresse transmise par l'en-tête peut être
 * falsifiée. La passerelle ne limite pas {@code /ecredit/**} ; ce frein est donc le seul.
 *
 * <p>Tout est en mémoire et par minute d'horloge : un redémarrage remet les compteurs à zéro,
 * ce qui ne coûte rien ici.</p>
 */
@Component
public class LimiteAppelsPublics {

    private static final int ADRESSES_MAX = 20_000;

    // Large : toute une agence sort par la meme adresse, et la page de garde fait deux appels a l'ouverture
    @Value("${ecredit.simulateur.public.appels-par-minute:120}")
    private int parAdresse;

    @Value("${ecredit.simulateur.public.appels-par-minute-total:3000}")
    private int total;

    private final ConcurrentHashMap<String, AtomicInteger> compteurs = new ConcurrentHashMap<>();
    private final AtomicInteger compteurTotal = new AtomicInteger();
    private volatile long minuteCourante = -1;

    /** Vrai si cet appel est admis ; faux s'il dépasse la limite de la minute en cours. */
    public boolean admet(String adresse) {
        return admet(adresse, System.currentTimeMillis() / 60_000L);
    }

    boolean admet(String adresse, long minute) {
        if (minute != minuteCourante) {
            synchronized (this) {
                if (minute != minuteCourante) {
                    compteurs.clear();
                    compteurTotal.set(0);
                    minuteCourante = minute;
                }
            }
        }
        if (compteurTotal.incrementAndGet() > total) {
            return false;
        }
        // Au-delà d'un très grand nombre d'adresses dans la même minute, les nouvelles partagent
        // un seul compteur : la mémoire reste bornée quoi qu'on envoie.
        String cle = adresse == null || adresse.isBlank() ? "?"
                : (compteurs.size() >= ADRESSES_MAX && !compteurs.containsKey(adresse) ? "*" : adresse);
        return compteurs.computeIfAbsent(cle, k -> new AtomicInteger()).incrementAndGet() <= parAdresse;
    }
}
