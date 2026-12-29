ALTER TABLE media DROP CONSTRAINT media_purpose_check;
ALTER TABLE media ADD CONSTRAINT media_purpose_check CHECK (purpose IN ('logo', 'photo', 'voice', 'profile', 'file'));
ALTER TABLE media ADD COLUMN file_name text, ADD COLUMN file_size integer, ADD COLUMN imported_from uuid;
CREATE UNIQUE INDEX media_imported_file ON media(owner_id, imported_from) WHERE imported_from IS NOT NULL;

ALTER TABLE comments ADD COLUMN files jsonb NOT NULL DEFAULT '[]';
ALTER TABLE tasks ADD COLUMN files jsonb NOT NULL DEFAULT '[]';
ALTER TABLE group_posts ADD COLUMN files jsonb NOT NULL DEFAULT '[]';
ALTER TABLE group_chat ADD COLUMN files jsonb NOT NULL DEFAULT '[]';

CREATE FUNCTION file_in_use(fid uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (
        SELECT FROM comments WHERE NOT deleted AND files @> jsonb_build_array(jsonb_build_object('id', fid))
        UNION ALL SELECT FROM tasks WHERE NOT deleted AND files @> jsonb_build_array(jsonb_build_object('id', fid))
        UNION ALL SELECT FROM group_posts WHERE NOT deleted AND files @> jsonb_build_array(jsonb_build_object('id', fid))
        UNION ALL SELECT FROM group_chat WHERE NOT deleted AND files @> jsonb_build_array(jsonb_build_object('id', fid))
    )
$$;

-- Also covers cascades, moderation and the replies removed along with a group post.
CREATE FUNCTION release_files() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.files <> '[]' THEN
        DELETE FROM media WHERE purpose = 'file'
            AND id IN (SELECT (f->>'id')::uuid FROM jsonb_array_elements(OLD.files) f)
            AND NOT file_in_use(id);
    END IF;
    RETURN NULL;
END
$$;
CREATE TRIGGER release_files AFTER DELETE OR UPDATE OF files, deleted ON comments FOR EACH ROW EXECUTE FUNCTION release_files();
CREATE TRIGGER release_files AFTER DELETE OR UPDATE OF files, deleted ON tasks FOR EACH ROW EXECUTE FUNCTION release_files();
CREATE TRIGGER release_files AFTER DELETE OR UPDATE OF files, deleted ON group_posts FOR EACH ROW EXECUTE FUNCTION release_files();
CREATE TRIGGER release_files AFTER DELETE OR UPDATE OF files, deleted ON group_chat FOR EACH ROW EXECUTE FUNCTION release_files();
