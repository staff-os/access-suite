-- 只撤销指定的身份会话，延迟执行的注销不得影响用户稍后创建的新会话。
ALTER TABLE iam_session ADD COLUMN idp_sid text;
ALTER TABLE iam_session ADD COLUMN forced boolean NOT NULL DEFAULT false;
CREATE INDEX idx_session_idp ON iam_session (idp_sid) WHERE idp_sid IS NOT NULL;
