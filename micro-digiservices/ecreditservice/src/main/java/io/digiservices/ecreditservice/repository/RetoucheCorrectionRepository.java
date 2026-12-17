package io.digiservices.ecreditservice.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.domain.UpdateFicheSignaletiqueDTO;
import io.digiservices.ecreditservice.dto.RetoucheValidationDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * V238 — ecrit dans digi la saisie retouchee par le valideur, avec sa trace.
 *
 * <p>Volontairement distinct de la mise a jour « personne physique » de l'ecran de correction apres
 * rejet : celle-ci remplace l'auteur de la fiche (id_user) par celui qui enregistre, et la regle V230
 * (le valideur n'est pas le saisisseur) lit cet auteur. Ici l'auteur reste l'agent, le valideur est
 * dans retouche_par_user_id, et le statut n'est pas touche : c'est la validation qui le passe a VALIDE
 * une fois SAF a jour.</p>
 */
@Repository
@RequiredArgsConstructor
public class RetoucheCorrectionRepository {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * Lot 3 — la retouche d'une fiche, pour l'ecran de detail : qui, quand, et les champs (liste JSON
     * lue en texte puis convertie). Vide si la fiche a ete validee telle que saisie.
     */
    public java.util.Optional<java.util.Map<String, Object>> lire(String codCliente) {
        java.util.List<java.util.Map<String, Object>> lignes = jdbcClient.sql("""
                        SELECT pp.retouche_par_user_id AS "retoucheParUserId",
                               TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS "retoucheParNom",
                               pp.retouche_le AS "retoucheLe",
                               pp.retouche_champs::text AS "champsJson"
                          FROM personne_physique pp
                          LEFT JOIN users u ON u.user_id = pp.retouche_par_user_id
                         WHERE pp.cod_cliente = :c AND pp.retouche_par_user_id IS NOT NULL
                        """)
                .param("c", codCliente).query().listOfRows();
        if (lignes.isEmpty()) {
            return java.util.Optional.empty();
        }
        java.util.Map<String, Object> l = new java.util.HashMap<>(lignes.get(0));
        Object json = l.remove("champsJson");
        try {
            l.put("champs", json == null ? java.util.List.of()
                    : objectMapper.readValue(String.valueOf(json), new com.fasterxml.jackson.core.type.TypeReference<java.util.List<java.util.Map<String, Object>>>() {}));
        } catch (JsonProcessingException e) {
            l.put("champs", java.util.List.of());
        }
        return java.util.Optional.of(l);
    }

    public int appliquer(RetoucheValidationDTO retouche, Long validateurId) {
        UpdateFicheSignaletiqueDTO f = retouche.getFiche();
        String champsJson;
        try {
            champsJson = objectMapper.writeValueAsString(retouche.getChamps());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Retouche illisible : " + e.getMessage(), e);
        }
        return jdbcClient.sql("""
                        UPDATE personne_physique SET
                            num_id = :numId, type_piece = :typePiece,
                            nom_cliente = :nomCliente, nom_client = :nomClient, prenom_client = :prenomClient,
                            tel_principal = :telPrincipal, tel_otro = :telOtro,
                            fec_vencim = :fecVencim, fech_nacimiento = :fechNacimiento,
                            lieux_naiss = :lieuxNaiss, nationalite = :nationalite, pays = :pays,
                            nom_beneficiario = :nomBeneficiario, relac_beneficiario = :relacBeneficiario,
                            det_direccion = :detDireccion, cod_provincia = :codProvincia, district = :district,
                            cod_canton = COALESCE(:codCanton, cod_canton),
                            cod_actividad = :codActividad, cod_profesion = :codProfesion, cod_sector = :codSector,
                            type_entre = :typeEntre, nbr_annee2 = :nbrAnnee2,
                            ind_sexo = :indSexo, est_civil = :estCivil, conjoint = :conjoint, nbr_enfant = :nbrEnfant,
                            type_habit = :typeHabit, nbr_annee = :nbrAnnee,
                            prov_serv_destino = :provServDestino,
                            retouche_par_user_id = :validateur,
                            retouche_le = CURRENT_TIMESTAMP,
                            retouche_champs = CAST(:champs AS jsonb),
                            updated_at = CURRENT_TIMESTAMP
                        WHERE cod_cliente = :codCliente
                        """)
                .param("numId", f.getNumId()).param("typePiece", f.getTypePiece())
                .param("nomCliente", io.digiservices.ecreditservice.validation.NomSaf.majuscules(f.getNomCliente())).param("nomClient", io.digiservices.ecreditservice.validation.NomSaf.majuscules(f.getNomClient())).param("prenomClient", io.digiservices.ecreditservice.validation.NomSaf.majuscules(f.getPrenomClient()))
                .param("telPrincipal", f.getTelPrincipal()).param("telOtro", f.getTelOtro())
                .param("fecVencim", f.getFecVencim()).param("fechNacimiento", f.getFechNacimiento())
                .param("lieuxNaiss", f.getLieuxNaiss()).param("nationalite", f.getNationalite()).param("pays", f.getPays())
                .param("nomBeneficiario", f.getNomBeneficiario()).param("relacBeneficiario", f.getRelacBeneficiario())
                .param("detDireccion", f.getDetDireccion()).param("codProvincia", f.getCodProvincia()).param("district", f.getDistrict())
                .param("codCanton", f.getCodCanton())
                .param("codActividad", f.getCodActividad()).param("codProfesion", f.getCodProfesion()).param("codSector", f.getCodSector())
                .param("typeEntre", f.getTypeEntre()).param("nbrAnnee2", f.getNbrAnnee2())
                .param("indSexo", f.getIndSexo()).param("estCivil", f.getEstCivil()).param("conjoint", f.getConjoint()).param("nbrEnfant", f.getNbrEnfant())
                .param("typeHabit", f.getTypeHabit()).param("nbrAnnee", f.getNbrAnnee())
                .param("provServDestino", f.getProvServDestino())
                .param("validateur", validateurId)
                .param("champs", champsJson)
                .param("codCliente", f.getCodCliente())
                .update();
    }
}
