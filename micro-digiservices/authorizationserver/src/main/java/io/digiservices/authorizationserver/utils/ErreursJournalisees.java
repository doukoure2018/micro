package io.digiservices.authorizationserver.utils;

import jakarta.servlet.RequestDispatcher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

import java.util.Map;

/**
 * Ecrit au journal chaque erreur qui aboutit a la page d'erreur, avec ce qu'il faut pour la
 * retrouver : le code REEL, le chemin demande, l'utilisateur et l'exception.
 *
 * <p>Pourquoi (04/12/2026) : des agents voyaient « 404 – Something went wrong » a la connexion.
 * Pour un navigateur, c'est le controleur d'erreur de Spring qui rend {@code error.html}, et non
 * {@code LoginController.error()} : son modele n'a pas d'attribut {@code message}, si bien que la
 * page affichait son texte par defaut, « 404 », QUEL QUE SOIT le code. Un 500 ou un 403 se
 * lisait donc « 404 », et rien au journal ne disait quelle adresse avait echoue.</p>
 *
 * <p>Les attributs rendus sont ceux de Spring, inchanges : cette classe ne fait qu'ecrire une
 * ligne. La page lit desormais {@code status} et {@code path}.</p>
 */
@Component
@Slf4j
public class ErreursJournalisees extends DefaultErrorAttributes {

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
        Map<String, Object> attributs = super.getErrorAttributes(request, options);
        try {
            Object chemin = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI, RequestAttributes.SCOPE_REQUEST);
            Object requete = request.getAttribute(RequestDispatcher.FORWARD_QUERY_STRING, RequestAttributes.SCOPE_REQUEST);
            Throwable cause = getError(request);
            String client = request.getParameter("client_id");
            log.warn("[PAGE D'ERREUR] {} {} sur {} | utilisateur={} | client_id={} | provenance={} | cause={}",
                    attributs.get("status"), attributs.get("error"), chemin,
                    request.getRemoteUser() == null ? "anonyme" : request.getRemoteUser(),
                    client == null ? "-" : client,
                    request.getHeader("Referer") == null ? "-" : request.getHeader("Referer"),
                    cause == null ? "-" : cause.getClass().getSimpleName() + " : " + cause.getMessage()
                            + (requete == null ? "" : " [" + requete + "]"));
        } catch (Exception e) {
            // Journaliser ne doit jamais empecher d'afficher la page d'erreur.
            log.warn("[PAGE D'ERREUR] {} (journalisation incomplete : {})", attributs.get("status"), e.getMessage());
        }
        return attributs;
    }
}
