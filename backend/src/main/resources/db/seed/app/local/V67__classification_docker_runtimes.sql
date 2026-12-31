-- 기존 로컬 샘플만 변경한다. 신규 등록은 R__local_zz_image_classification.sql에서 처리한다.
UPDATE processor_version
SET runtime_ref = CASE module_id
        WHEN 'image.classification.infer.v1' THEN 'pytorch:torch251-cu124-v1'
        WHEN 'image.classification.evaluate.v1' THEN 'pytorch-sklearn:torch251-cu124-v1'
    END,
    updated_at = CURRENT_TIMESTAMP, updated_by = '0'
WHERE runtime_ref = 'local-python'
  AND ((module_id = 'image.classification.infer.v1'
        AND code_ref = 'local/image-classification-infer-v1'
        AND processor_version_id IN ('daae6f4d-5cc3-59f9-8138-8d540d033f48', 'c3988920-6c87-5447-823c-664d6bfa1448'))
    OR (module_id = 'image.classification.evaluate.v1'
        AND code_ref = 'local/image-classification-evaluate-v1'
        AND processor_version_id IN ('e157911f-a606-5773-be1c-92cb1ac91b59', '0cde54f2-2c35-5e33-86fe-462c8d67dbdb')));
