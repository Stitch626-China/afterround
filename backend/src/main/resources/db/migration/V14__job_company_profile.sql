-- V14：公司资料结构化（业务主体 / 行业 / 企业性质）+ 岗位任职要求与公司介绍原文

ALTER TABLE companies ADD COLUMN business TEXT;
ALTER TABLE companies ADD COLUMN industry VARCHAR(64);
ALTER TABLE companies ADD COLUMN ownership_type VARCHAR(32);

ALTER TABLE companies ADD CONSTRAINT ck_companies_ownership_type
    CHECK (ownership_type IS NULL
        OR ownership_type IN ('SOE', 'PRIVATE', 'FOREIGN', 'JOINT_VENTURE', 'OTHER'));

COMMENT ON COLUMN companies.business IS '业务主体 / 主营业务';
COMMENT ON COLUMN companies.industry IS '行业 / 领域';
COMMENT ON COLUMN companies.ownership_type IS '企业性质：SOE 国企 / PRIVATE 民企 / FOREIGN 外企 / JOINT_VENTURE 合资 / OTHER 其他';

ALTER TABLE job_positions ADD COLUMN requirements TEXT;
ALTER TABLE job_positions ADD COLUMN company_raw_text TEXT;

COMMENT ON COLUMN job_positions.requirements IS '任职要求摘要（硬性条件与加分项）';
COMMENT ON COLUMN job_positions.company_raw_text IS '公司介绍截图的 OCR 原文；未上传公司介绍图时为 null';
