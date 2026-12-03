package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Le releve des personnes physiques creees depuis une date, avec la date des DONNEES de la copie
 * lue. Les deux voyagent ensemble : une liste sans sa date ne dit pas de quel jour elle parle, et
 * la sauvegarde n'est pas toujours renouvelee (incident du 21 au 24/11/2026).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MembresAnomalieReleveDto {

    /** ISO local ({@code 2026-12-02T17:28:10}) ; {@code null} si la base ne laisse pas lire son historique. */
    private String dateCopie;
    private List<MembreAnomalieDto> membres;
}
