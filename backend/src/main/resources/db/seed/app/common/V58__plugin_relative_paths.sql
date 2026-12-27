UPDATE processor_version
SET code_ref = CASE code_ref
    WHEN 'local-image-rotate-v1' THEN 'local/image-rotate-v1'
    WHEN 'local-image-classification-train-v1' THEN 'local/image-classification-train-v1'
    WHEN 'local-image-classification-infer-v1' THEN 'local/image-classification-infer-v1'
    WHEN 'local-image-classification-evaluate-v1' THEN 'local/image-classification-evaluate-v1'
    WHEN 'local-image-classification-train-torch-v1' THEN 'local/image-classification-train-torch-v1'
    WHEN 'local-example:1:v1' THEN 'local/example-1-v1'
    WHEN 'local-example:2:v1' THEN 'local/example-2-v1'
    WHEN 'local-example:3:v1' THEN 'local/example-3-v1'
    ELSE code_ref END,
    updated_at = CURRENT_TIMESTAMP, updated_by = '0'
WHERE execution_type = 'PYTHON_SCRIPT' AND code_ref IN (
    'local-image-rotate-v1',
    'local-image-classification-train-v1',
    'local-image-classification-infer-v1',
    'local-image-classification-evaluate-v1',
    'local-image-classification-train-torch-v1',
    'local-example:1:v1',
    'local-example:2:v1',
    'local-example:3:v1'
);
