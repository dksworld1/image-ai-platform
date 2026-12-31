-- 단순 재사용은 제외하고 서로 다른 출처가 둘 이상이면 미확인으로 남긴다.
INSERT INTO artifact_provenance(artifact_id,origin_type,attempt_output_id,dataset_id,dataset_version_id,
    dataset_name,dataset_version_no,dataset_kind,label_version_id,label_name,label_version_no,
    recorded_via,created_at,updated_at,created_by,updated_by)
SELECT c.aid,c.kind,c.oid,c.did,c.vid,d.name,v.version_number,c.scope_kind,c.lid,l.name,l.version_number,
    'BACKFILL',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'0','0'
FROM (
    SELECT candidates.*,COUNT(*) OVER(PARTITION BY aid) AS matches_count FROM (
        SELECT artifact_id AS aid,'PROCESSOR_OUTPUT' AS kind,attempt_output_id AS oid,
               CAST(NULL AS VARCHAR(36)) AS did,CAST(NULL AS VARCHAR(36)) AS vid,
               CAST(NULL AS VARCHAR(10)) AS scope_kind,CAST(NULL AS VARCHAR(36)) AS lid
        FROM processor_attempt_output
        UNION
        SELECT artifact_id,CASE WHEN source_type='labels' THEN 'LABEL_VERSION' ELSE 'DATASET_VERSION' END,
               NULL,dataset_id,version_id,CASE WHEN source_type='dataset' THEN dataset_kind END,label_version_id
        FROM model_training_run_input WHERE source_type IN ('dataset','labels')
        UNION
        SELECT image_artifact_id,'DATASET_VERSION',NULL,dataset_id,dataset_version_id,'images',NULL
        FROM model_training_run WHERE pipeline_version_id IS NULL
        UNION
        SELECT label_artifact_id,'LABEL_VERSION',NULL,dataset_id,dataset_version_id,NULL,label_version_id
        FROM model_training_run WHERE pipeline_version_id IS NULL
        UNION
        SELECT resolved_artifact_id,'DATASET_VERSION',NULL,dataset_id,version_id,kind,NULL
        FROM model_inference_input WHERE dataset_id IS NOT NULL AND artifact_id IS NULL
    ) candidates WHERE aid IS NOT NULL
) c JOIN artifact a ON a.artifact_id=c.aid
LEFT JOIN dataset d ON d.dataset_id=c.did AND d.workspace_id=a.workspace_id
LEFT JOIN dataset_version v ON v.version_id=c.vid AND v.dataset_id=d.dataset_id
LEFT JOIN dataset_label_version l ON l.label_version_id=c.lid AND l.version_id=v.version_id
WHERE c.matches_count=1 AND NOT EXISTS(SELECT 1 FROM artifact_provenance p WHERE p.artifact_id=c.aid)
  AND (c.oid IS NOT NULL OR (v.version_id IS NOT NULL AND
      ((c.kind='DATASET_VERSION' AND c.scope_kind IN ('images','files','both') AND c.lid IS NULL)
        OR (c.kind='LABEL_VERSION' AND c.lid IS NOT NULL))));
