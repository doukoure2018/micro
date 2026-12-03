package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * Une personne physique de SAF telle que l'alerte « membres en anomalie » a besoin de la lire
 * (demande du 03/12/2026). Ce sont les champs BRUTS : dire lesquels sont en defaut est le travail
 * de {@code MembreAnomalieVerdict}, dans ecreditservice, pour que la regle se teste sans base.
 *
 * <p>Lu dans la base de SAUVEGARDE, a la demande de la direction : le releve est quotidien et ne
 * doit pas peser sur la production. La copie a un jour de retard.</p>
 *
 * <p>Ce que la comparaison avec l'export BI de KALOUM (755 membres, 03/12/2026) a etabli :
 * les 755 sont retrouves par ces champs ; le type de piece 108 « NUMERO TELEPHONE » n'est pas
 * une piece d'identite et la BI l'ignore, il est donc exclu des trois compteurs de pieces.</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MembreAnomalieDto {

    private String codCliente;
    private String nomCliente;
    /** Le point de service du membre ({@code CL.CL_CLIENTES.COD_AGENCIA}) et son nom. */
    private String codAgence;
    private String desAgence;
    /** {@code FEC_INGRESO} : le jour de la creation du membre. */
    private LocalDate dateAdhesion;
    private String telPrincipal;
    private String codProfesion;
    /** 199 « A NE PAS UTILISER » = secteur d'activite non renseigne (87 cas sur 87 a KALOUM). */
    private String codActividad;
    /** {@code CL.CL_DATOS_ASOCIADO.FECH_NACIMIENTO} ; la fiche du membre ne la porte pas. */
    private LocalDate dateNaissance;
    /** Pieces d'identite, type 108 exclu. Zero = aucune piece. */
    private int nbPieces;
    /** Parmi elles, celles qui n'ont pas de date d'expiration. */
    private int nbSansDate;
    /** Parmi elles, celles dont le numero est vide. */
    private int nbSansNumero;
    /** Le compte le plus ANCIEN du membre : celui que SAF ouvre a la creation. */
    private String numCuenta;
    /** L'usager de ce compte ({@code COD_USUARIO}) : celui qui a cree le membre. */
    private String creePar;
    private String nomCreePar;
    private LocalDate dateOuvertureCompte;
    private int nbComptes;
    /** L'usager qui a saisi la premiere piece ({@code COD_USUARIO_CREA}) : repli quand le membre n'a aucun compte. */
    private String pieceCreeePar;
    private String nomPieceCreeePar;
}
