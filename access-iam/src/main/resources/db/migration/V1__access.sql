CREATE TABLE iam_site (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), name varchar(100) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO iam_site(name) VALUES ('统一工作台');

CREATE TABLE iam_user (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    site_id uuid NOT NULL REFERENCES iam_site, issuer text NOT NULL, subject text,
    username varchar(80) NOT NULL UNIQUE, display_name varchar(100) NOT NULL, email varchar(255),
    state varchar(16) NOT NULL CHECK (state IN ('ACTIVE','DISABLED','PENDING','FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(issuer,subject)
);
CREATE TABLE iam_org (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), parent_id uuid REFERENCES iam_org,
    name varchar(100) NOT NULL, UNIQUE NULLS NOT DISTINCT(parent_id,name)
);
CREATE TABLE iam_user_org (
    user_id uuid REFERENCES iam_user, org_id uuid REFERENCES iam_org, PRIMARY KEY(user_id,org_id)
);
CREATE TABLE iam_group (id uuid PRIMARY KEY DEFAULT gen_random_uuid(),name varchar(100) NOT NULL UNIQUE);
CREATE TABLE iam_group_member (
    group_id uuid REFERENCES iam_group, user_id uuid REFERENCES iam_user, PRIMARY KEY(group_id,user_id)
);
CREATE TABLE product (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), product_key text NOT NULL UNIQUE, name varchar(100) NOT NULL);
CREATE TABLE product_release (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), product_id uuid NOT NULL REFERENCES product,
    version text NOT NULL, digest text NOT NULL, definition jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(product_id,version)
);
CREATE TABLE product_instance (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), instance_key text NOT NULL UNIQUE,
    release_id uuid NOT NULL REFERENCES product_release, name varchar(100) NOT NULL, upstream text NOT NULL,
    enabled boolean NOT NULL DEFAULT false, retired boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE product_action (
    release_id uuid REFERENCES product_release, code text NOT NULL, name varchar(100) NOT NULL,
    PRIMARY KEY(release_id,code)
);
CREATE TABLE product_menu (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), release_id uuid NOT NULL REFERENCES product_release,
    code text NOT NULL, name varchar(100) NOT NULL, path text NOT NULL, required_action text NOT NULL, position int NOT NULL,
    UNIQUE(release_id,code), FOREIGN KEY(release_id,required_action) REFERENCES product_action
);
CREATE TABLE product_route (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), release_id uuid NOT NULL REFERENCES product_release,
    method varchar(10) NOT NULL, path text NOT NULL, required_action text NOT NULL,
    UNIQUE(release_id,method,path), FOREIGN KEY(release_id,required_action) REFERENCES product_action
);
CREATE TABLE product_deployment (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), instance_id uuid NOT NULL REFERENCES product_instance,
    release_id uuid NOT NULL REFERENCES product_release, previous_release_id uuid REFERENCES product_release,
    revision bigint NOT NULL, actor uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE iam_role (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code text NOT NULL UNIQUE, name varchar(100) NOT NULL,
    product_id uuid REFERENCES product, builtin boolean NOT NULL DEFAULT false
);
CREATE TABLE iam_role_action (
    role_id uuid REFERENCES iam_role ON DELETE CASCADE, action text NOT NULL, PRIMARY KEY(role_id,action)
);
CREATE TABLE iam_role_binding (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), role_id uuid NOT NULL REFERENCES iam_role, instance_id uuid REFERENCES product_instance,
    subject_type varchar(10) NOT NULL CHECK (subject_type IN ('USER','GROUP','ORG')), subject_id uuid NOT NULL, valid_until timestamptz,
    UNIQUE NULLS NOT DISTINCT(role_id,instance_id,subject_type,subject_id)
);
CREATE INDEX binding_subject ON iam_role_binding(subject_id,subject_type,instance_id);
CREATE TABLE iam_session (
    sid text PRIMARY KEY, user_id uuid NOT NULL REFERENCES iam_user, started_at timestamptz NOT NULL DEFAULT now(),
    last_seen timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz
);
CREATE INDEX idx_session_user ON iam_session(user_id);
CREATE TABLE portal_preference (
    user_id uuid PRIMARY KEY REFERENCES iam_user, settings jsonb NOT NULL DEFAULT '{}'
);
CREATE TABLE policy_revision (id int PRIMARY KEY CHECK(id=1), revision bigint NOT NULL);
INSERT INTO policy_revision VALUES(1,1);
CREATE TABLE audit_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), request_id text NOT NULL,
    actor text NOT NULL, instance_key text, action text NOT NULL, result text NOT NULL,
    reason text NOT NULL DEFAULT '', revision bigint, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_time ON audit_event(created_at DESC);
CREATE INDEX audit_trace ON audit_event(request_id);
CREATE TABLE event_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), kind text NOT NULL, subject_id uuid NOT NULL,
    payload jsonb NOT NULL, created_at timestamptz DEFAULT now(), sent_at timestamptz, attempts int DEFAULT 0
);
CREATE VIEW user_permissions AS
SELECT DISTINCT u.id user_id,b.instance_id,a.action,b.valid_until
FROM iam_user u
JOIN iam_role_binding b ON (b.subject_type='USER' AND b.subject_id=u.id)
 OR (b.subject_type='GROUP' AND EXISTS (SELECT 1 FROM iam_group_member gm WHERE gm.group_id=b.subject_id AND gm.user_id=u.id))
 OR (b.subject_type='ORG' AND EXISTS (SELECT 1 FROM iam_user_org uo WHERE uo.org_id=b.subject_id AND uo.user_id=u.id))
JOIN iam_role r ON r.id=b.role_id
JOIN iam_role_action a ON a.role_id=r.id
LEFT JOIN product_instance i ON b.instance_id=i.id
LEFT JOIN product_release rel ON rel.id=i.release_id
WHERE u.state='ACTIVE' AND (b.valid_until IS NULL OR b.valid_until>now())
 AND ((b.instance_id IS NULL AND r.product_id IS NULL AND r.builtin)
   OR (r.product_id=rel.product_id AND i.enabled AND NOT i.retired AND EXISTS(
     SELECT 1 FROM product_action pa WHERE pa.release_id=i.release_id AND pa.code=a.action)));
INSERT INTO iam_role(code,name,builtin) VALUES ('administrator','平台管理员',true);
INSERT INTO iam_role_action SELECT id,'platform.admin' FROM iam_role WHERE code='administrator';
INSERT INTO iam_org(name) VALUES ('总部');
