-- These are deliberate publication drafts; no new rewards become active during migration.
INSERT INTO reward_budget (budget_id,total_credit) VALUES ('model_first_use_v1',0),('first_game_v1',0),('contribution_v1',0),('invitation_v1',0)
ON DUPLICATE KEY UPDATE budget_id=VALUES(budget_id);
INSERT INTO reward_rule (rule_id,version,title,budget_id,reward_credit,state) VALUES
 ('first_model_use',1,'首次完成付费模型使用','model_first_use_v1',10,'PAUSED'),
 ('first_game',1,'体验游戏挑战','first_game_v1',10,'PAUSED'),
 ('contribution',1,'成果采纳','contribution_v1',10,'PAUSED'),
 ('invite_contributor',1,'独立成果采纳邀请奖励','invitation_v1',10,'PAUSED'),
 ('invite_inviter',1,'独立成果采纳邀请奖励','invitation_v1',10,'PAUSED')
ON DUPLICATE KEY UPDATE rule_id=VALUES(rule_id);
