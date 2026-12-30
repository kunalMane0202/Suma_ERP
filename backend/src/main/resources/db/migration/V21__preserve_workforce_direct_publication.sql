ALTER TABLE workforce_planner_config
    ALTER COLUMN approval_required SET DEFAULT FALSE;

UPDATE workforce_planner_config
SET approval_required = FALSE
WHERE id = 1;
