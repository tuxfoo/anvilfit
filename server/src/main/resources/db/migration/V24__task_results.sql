-- Tasks that record a result (a plank time, reps in two minutes, a 1 km time), tasks in parts (a
-- fitness test), weekly tasks and tasks on chosen days, and tasks members set for themselves.

-- For repeat = 'DAYS': ISO days of the week, 1 = Monday … 7 = Sunday.
ALTER TABLE tasks ADD COLUMN weekdays SMALLINT[];
-- What the member records: {"kind": "time|reps|distance|weight|number", "unit": …, "better": "higher|lower", "timerSeconds": …}.
ALTER TABLE tasks ADD COLUMN measure JSONB;
-- Parts of the task, in order: [{"id": …, "title": …, "details": …, "measure": {…}}]. Done when every part is.
ALTER TABLE tasks ADD COLUMN parts JSONB;
-- A member's own task (created_by is the member, and it's for them alone; coaches don't see it).
ALTER TABLE tasks ADD COLUMN personal BOOLEAN NOT NULL DEFAULT FALSE;

-- A recorded result or a ticked-off part, per task day. part_id '' is the task itself.
-- Values are in base units: seconds, metres, kilograms, reps, or the coach's own unit.
CREATE TABLE task_results (
    instance_id UUID NOT NULL REFERENCES task_instances (id) ON DELETE CASCADE,
    part_id     TEXT NOT NULL DEFAULT '',
    value       DOUBLE PRECISION,
    done_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (instance_id, part_id)
);

CREATE INDEX tasks_personal_idx ON tasks (created_by) WHERE personal AND NOT deleted;
