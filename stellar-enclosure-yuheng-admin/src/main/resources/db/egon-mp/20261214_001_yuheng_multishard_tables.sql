-- 20261214_001 Yuheng unified EgonModel org_id/dept_id alignment and multi-shard physical table expansion (t1..t7).
DO $egon$
DECLARE
    suffix text;
    logical_table text;
    fk_rec record;
    fk_def text;
    new_fk_name text;
    sharded_tables constant text[] := ARRAY[
        'gateway_group',
        'gateway_application',
        'gateway_application_credential',
        'gateway_hmac_nonce',
        'gateway_business_domain',
        'gateway_entity_domain',
        'gateway_interface_group',
        'gateway_operation',
        'gateway_definition_set',
        'gateway_operation_definition',
        'gateway_definition_set_operation',
        'gateway_draft',
        'gateway_route_draft',
        'gateway_policy_draft',
        'gateway_release',
        'gateway_release_content',
        'gateway_release_attempt',
        'gateway_release_target',
        'gateway_release_publication',
        'gateway_idempotency_record',
        'gateway_audit_log',
        'gateway_call_event_summary',
        'gateway_call_metric_minute',
        'gateway_call_event_consume_failure',
        'gateway_mcp_server',
        'gateway_mcp_app_artifact',
        'gateway_mcp_remote_provider',
        'gateway_mcp_remote_capability',
        'gateway_mcp_remote_mount_draft',
        'gateway_mcp_resource_draft',
        'gateway_mcp_resource_template_draft',
        'gateway_mcp_prompt_draft',
        'gateway_mcp_task_policy_draft',
        'gateway_mcp_app_binding_draft',
        'gateway_mcp_remote_tool_draft',
        'gateway_mcp_approval',
        'gateway_mcp_task_instance',
        'gateway_mcp_managed_tool_override',
        'gateway_openapi_snapshot',
        'gateway_openapi_sync_state',
        'gateway_llm_channel',
        'gateway_llm_model'
    ];
BEGIN
    IF current_setting('egon_migration.role') <> 'SHARD' OR current_schema() <> 'public' THEN
        RAISE EXCEPTION 'Yuheng multi-shard schema requires the Yuheng shard role in public schema';
    END IF;

    IF to_regclass('public.gateway_url_exposure_t0') IS NOT NULL THEN
        ALTER TABLE public.gateway_url_exposure_t0
            ADD COLUMN IF NOT EXISTS org_id bigint NOT NULL DEFAULT 0,
            ADD COLUMN IF NOT EXISTS dept_id bigint NOT NULL DEFAULT 0,
            DROP CONSTRAINT IF EXISTS fk_url_exposure_group,
            DROP CONSTRAINT IF EXISTS fk_url_exposure_release;
    END IF;

    FOREACH logical_table IN ARRAY sharded_tables LOOP
        EXECUTE format(
            'ALTER TABLE public.%1$s_t0 ADD COLUMN IF NOT EXISTS org_id bigint NOT NULL DEFAULT 0, ADD COLUMN IF NOT EXISTS dept_id bigint NOT NULL DEFAULT 0',
            logical_table
        );
    END LOOP;

    FOREACH suffix IN ARRAY ARRAY['t1', 't2', 't3', 't4', 't5', 't6', 't7'] LOOP
        FOREACH logical_table IN ARRAY sharded_tables LOOP
            EXECUTE format(
                'CREATE TABLE IF NOT EXISTS public.%1$s_%2$s (LIKE public.%1$s_t0 INCLUDING ALL)',
                logical_table,
                suffix
            );
        END LOOP;

        FOR fk_rec IN
            SELECT t.relname AS src_table, c.conname, pg_catalog.pg_get_constraintdef(c.oid) AS condef
            FROM pg_catalog.pg_constraint c
            JOIN pg_catalog.pg_class t ON t.oid = c.conrelid
            JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
            WHERE n.nspname = 'public'
              AND c.contype = 'f'
              AND t.relname LIKE 'gateway_%\_t0' ESCAPE '\'
              AND t.relname <> 'gateway_url_exposure_t0'
            ORDER BY t.relname, c.conname
        LOOP
            new_fk_name := left(fk_rec.conname, 58) || '_' || suffix;
            fk_def := regexp_replace(fk_rec.condef, '_t0\y', '_' || suffix, 'g');
            IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_constraint WHERE conname = new_fk_name) THEN
                EXECUTE format(
                    'ALTER TABLE public.%1$s ADD CONSTRAINT %2$I %3$s',
                    regexp_replace(fk_rec.src_table, '_t0$', '_' || suffix),
                    new_fk_name,
                    fk_def
                );
            END IF;
        END LOOP;
    END LOOP;
END
$egon$;
