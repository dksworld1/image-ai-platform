UPDATE pipeline_version
SET description = (SELECT p.description FROM pipeline p WHERE p.pipeline_id = pipeline_version.pipeline_id),
    updated_at = CURRENT_TIMESTAMP, updated_by = '0'
WHERE version_no = 1 AND description IS NULL
  AND EXISTS (SELECT 1 FROM pipeline p WHERE p.pipeline_id = pipeline_version.pipeline_id AND p.description IS NOT NULL);
