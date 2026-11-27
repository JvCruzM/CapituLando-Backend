ALTER TABLE ideas ADD COLUMN IF NOT EXISTS client_id VARCHAR(100);
ALTER TABLE ideas ADD COLUMN IF NOT EXISTS category VARCHAR(100);
ALTER TABLE ideas ADD COLUMN IF NOT EXISTS sort_order INTEGER NOT NULL DEFAULT 0;
ALTER TABLE goals ADD COLUMN IF NOT EXISTS client_id VARCHAR(100);
ALTER TABLE goals ADD COLUMN IF NOT EXISTS completed BOOLEAN;
ALTER TABLE goals ADD COLUMN IF NOT EXISTS sort_order INTEGER NOT NULL DEFAULT 0;
UPDATE ideas SET client_id=id::text WHERE client_id IS NULL;
UPDATE goals SET client_id=id::text WHERE client_id IS NULL;
ALTER TABLE ideas ALTER COLUMN client_id SET NOT NULL;
ALTER TABLE goals ALTER COLUMN client_id SET NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS ideas_owner_client_key ON ideas(profile_id,client_id);
CREATE UNIQUE INDEX IF NOT EXISTS goals_owner_client_key ON goals(profile_id,client_id);
CREATE UNIQUE INDEX IF NOT EXISTS stories_id_profile_key ON stories(id,profile_id);

CREATE TABLE IF NOT EXISTS collection_revisions (
  id VARCHAR(120) PRIMARY KEY,
  profile_id UUID NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
  section VARCHAR(10) NOT NULL CHECK(section IN ('ideas','goals')),
  revision BIGINT NOT NULL DEFAULT 0 CHECK(revision>=0),
  UNIQUE(profile_id,section)
);

-- IDs opcionais também podem ser preenchidos pelos cadastros relacionais do web.
CREATE OR REPLACE FUNCTION collection_client_id() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.client_id IS NULL THEN NEW.client_id := NEW.id::text; END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS ideas_client_id ON ideas;
CREATE TRIGGER ideas_client_id BEFORE INSERT ON ideas FOR EACH ROW EXECUTE FUNCTION collection_client_id();
DROP TRIGGER IF EXISTS goals_client_id ON goals;
CREATE TRIGGER goals_client_id BEFORE INSERT ON goals FOR EACH ROW EXECUTE FUNCTION collection_client_id();

-- A transferência é atômica com a migration Flyway/transação do script.
DO $$
DECLARE doc RECORD; item JSONB; owner UUID; project UUID; position INTEGER; skipped INTEGER := 0;
BEGIN
  FOR doc IN SELECT * FROM workspace_sections WHERE id LIKE '%:ideas' OR id LIKE '%:goals' LOOP
    owner := split_part(doc.id,':',1)::uuid;
    IF NOT EXISTS(SELECT 1 FROM profiles WHERE id=owner) THEN
      RAISE EXCEPTION 'Documento de coleção sem perfil correspondente';
    END IF;
    IF jsonb_typeof(doc.content::jsonb)<>'array' THEN
      RAISE EXCEPTION 'Documento de coleção inválido';
    END IF;
    position := 0;
    FOR item IN SELECT value FROM jsonb_array_elements(doc.content::jsonb) LOOP
      project := NULLIF(item->>'projectId','')::uuid;
      IF (project IS NOT NULL AND NOT EXISTS(SELECT 1 FROM stories WHERE id=project AND profile_id=owner))
         OR (doc.id LIKE '%:ideas' AND project IS NULL) THEN
        skipped := skipped + 1;
        CONTINUE;
      END IF;
      IF doc.id LIKE '%:ideas' THEN
        INSERT INTO ideas(profile_id,story_id,client_id,content,category,sort_order,created_at)
        VALUES(owner,project,item->>'id',item->>'content',item->>'category',position,
          COALESCE(NULLIF(item->>'createdAt','')::timestamptz,now()))
        ON CONFLICT(profile_id,client_id) DO UPDATE SET story_id=EXCLUDED.story_id,
          content=EXCLUDED.content,category=EXCLUDED.category,sort_order=EXCLUDED.sort_order;
      ELSE
        INSERT INTO goals(profile_id,story_id,client_id,title,unit,current_value,target_value,completed,sort_order)
        VALUES(owner,project,item->>'id',item->>'title',item->>'unit',(item->>'current')::int,
          (item->>'target')::int,(item->>'completed')::boolean,position)
        ON CONFLICT(profile_id,client_id) DO UPDATE SET story_id=EXCLUDED.story_id,
          title=EXCLUDED.title,unit=EXCLUDED.unit,current_value=EXCLUDED.current_value,
          target_value=EXCLUDED.target_value,completed=EXCLUDED.completed,sort_order=EXCLUDED.sort_order;
      END IF;
      position := position + 1;
    END LOOP;
    INSERT INTO collection_revisions(id,profile_id,section,revision)
    VALUES(doc.id,owner,split_part(doc.id,':',2),doc.revision)
    ON CONFLICT(id) DO UPDATE SET revision=GREATEST(collection_revisions.revision,EXCLUDED.revision);
  END LOOP;
  RAISE NOTICE 'Registros de livros inexistentes ignorados: %', skipped;
END $$;
DELETE FROM workspace_sections WHERE id LIKE '%:ideas' OR id LIKE '%:goals';
DO $$ BEGIN
  IF NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conrelid='workspace_sections'::regclass
      AND conname='workspace_relational_collections_check') THEN
    ALTER TABLE workspace_sections ADD CONSTRAINT workspace_relational_collections_check
      CHECK(id NOT LIKE '%:ideas' AND id NOT LIKE '%:goals');
  END IF;
END $$;

-- Vínculos de livros devem sempre pertencer ao mesmo perfil.
DO $$ DECLARE constraint_row RECORD; BEGIN
  FOR constraint_row IN SELECT conrelid::regclass AS tbl,conname FROM pg_constraint
    WHERE contype='f' AND conrelid IN ('ideas'::regclass,'goals'::regclass)
      AND confrelid='stories'::regclass LOOP
    EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I',constraint_row.tbl,constraint_row.conname);
  END LOOP;
END $$;
ALTER TABLE ideas ADD CONSTRAINT ideas_owned_story_fk FOREIGN KEY(story_id,profile_id)
  REFERENCES stories(id,profile_id) ON DELETE CASCADE;
ALTER TABLE goals ADD CONSTRAINT goals_owned_story_fk FOREIGN KEY(story_id,profile_id)
  REFERENCES stories(id,profile_id) ON DELETE CASCADE;

-- Escritas externas e exclusões em cascata também invalidam revisões antigas.
CREATE OR REPLACE FUNCTION touch_collection_revision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE owner UUID;
BEGIN
  IF current_setting('capitulando.collection_write',true)='on' THEN RETURN NULL; END IF;
  owner := CASE WHEN TG_OP='DELETE' THEN OLD.profile_id ELSE NEW.profile_id END;
  IF EXISTS(SELECT 1 FROM profiles WHERE id=owner) THEN
    INSERT INTO collection_revisions(id,profile_id,section,revision)
    VALUES(owner::text||':'||TG_TABLE_NAME,owner,TG_TABLE_NAME,1)
    ON CONFLICT(id) DO UPDATE SET revision=collection_revisions.revision+1;
  END IF;
  RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS ideas_revision ON ideas;
CREATE TRIGGER ideas_revision AFTER INSERT OR UPDATE OR DELETE ON ideas
  FOR EACH ROW EXECUTE FUNCTION touch_collection_revision();
DROP TRIGGER IF EXISTS goals_revision ON goals;
CREATE TRIGGER goals_revision AFTER INSERT OR UPDATE OR DELETE ON goals
  FOR EACH ROW EXECUTE FUNCTION touch_collection_revision();
