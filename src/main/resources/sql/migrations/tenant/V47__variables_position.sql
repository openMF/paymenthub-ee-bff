-- PHEE-528: the importer orders a workflow's variable records by their Zeebe record position (it used
-- the broker's wall-clock timestamp, which can go back), and a variable has one row per (instance, name).

ALTER TABLE `variables` ADD COLUMN `POSITION` bigint(20) DEFAULT NULL;

-- Nothing stopped two rows for one variable; keep the newest (highest ID) before adding the key.
DELETE older FROM `variables` older
  JOIN `variables` newer
    ON newer.`WORKFLOW_INSTANCE_KEY` = older.`WORKFLOW_INSTANCE_KEY`
   AND newer.`NAME` = older.`NAME`
   AND newer.`ID` > older.`ID`;

CREATE UNIQUE INDEX `uk_variables_instance_name` ON `variables` (`WORKFLOW_INSTANCE_KEY`, `NAME`);
