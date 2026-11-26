-- 会议空间半自动向导：保存决策、需求与版本；正式画布和商品清单仍复用现有表。
create table if not exists office_meeting_wizard (
    wizard_id varchar(64) primary key,
    floor_id varchar(64) not null references office_design_floor(floor_id) on delete cascade,
    zone_id varchar(128) not null,
    rule_version varchar(32) not null,
    status varchar(20) not null default 'DRAFT',
    current_node_id varchar(64),
    revision integer not null default 1,
    base_canvas_revision integer not null,
    base_scheme_token varchar(64),
    space_fingerprint varchar(64) not null,
    answers_json jsonb not null default '{}'::jsonb,
    requirements_json jsonb,
    requirements_fingerprint varchar(64),
    layout_input_fingerprint varchar(64),
    layout_fingerprint varchar(64),
    applied_canvas_revision integer,
    confirmed_confirmation_id varchar(64),
    created_by varchar(64),
    updated_by varchar(64),
    created_at timestamp not null default now(),
    updated_at timestamp not null default now(),
    completed_at timestamp,
    constraint ck_office_meeting_wizard_status
        check (status in ('DRAFT', 'SELECTING', 'COMPLETED')),
    constraint ck_office_meeting_wizard_revision check (revision >= 1),
    constraint ck_office_meeting_wizard_answers_object
        check (jsonb_typeof(answers_json) = 'object'),
    constraint ck_office_meeting_wizard_requirements_object
        check (requirements_json is null or jsonb_typeof(requirements_json) = 'object'),
    constraint ck_office_meeting_wizard_completion
        check ((status = 'COMPLETED') = (completed_at is not null))
);

create unique index if not exists uk_office_meeting_wizard_zone
    on office_meeting_wizard(floor_id, zone_id);
create index if not exists idx_office_meeting_wizard_floor_status
    on office_meeting_wizard(floor_id, status);

-- Guided draft layouts and selections; formal canvas/cart are only changed by /confirm.
alter table office_meeting_wizard add column if not exists selected_layout_id varchar(64);
alter table office_meeting_wizard add column if not exists existing_furniture_policy varchar(20) not null default 'ERROR';

create table if not exists office_meeting_wizard_layout (
    layout_id varchar(64) primary key,
    wizard_id varchar(64) not null references office_meeting_wizard(wizard_id) on delete cascade,
    candidate_key varchar(64) not null,
    name varchar(100) not null,
    objects_json jsonb not null,
    metrics_json jsonb not null default '{}'::jsonb,
    input_fingerprint varchar(64) not null,
    layout_fingerprint varchar(64) not null,
    sort_order integer not null default 0,
    created_at timestamp not null default now(),
    constraint uk_meeting_wizard_layout_candidate unique(wizard_id, input_fingerprint, candidate_key),
    constraint ck_meeting_wizard_layout_objects_array check(jsonb_typeof(objects_json)='array'),
    constraint ck_meeting_wizard_layout_metrics_object check(jsonb_typeof(metrics_json)='object')
);
create index if not exists idx_meeting_wizard_layout_order on office_meeting_wizard_layout(wizard_id, sort_order, layout_id);

create table if not exists office_meeting_wizard_selection (
    selection_id varchar(64) primary key,
    wizard_id varchar(64) not null references office_meeting_wizard(wizard_id) on delete cascade,
    group_id varchar(255) not null,
    layout_id varchar(64) not null references office_meeting_wizard_layout(layout_id) on delete cascade,
    product_id varchar(128) not null,
    variant_id varchar(128) not null,
    rspu_id varchar(128) not null,
    product_snapshot_json jsonb not null,
    constraint_fingerprint varchar(64) not null,
    created_at timestamp not null default now(),
    updated_at timestamp not null default now(),
    constraint uk_meeting_wizard_selection_group unique(wizard_id, group_id),
    constraint ck_meeting_wizard_selection_snapshot_object check(jsonb_typeof(product_snapshot_json)='object')
);
