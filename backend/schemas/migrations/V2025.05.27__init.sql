create table user_credentials
(
    user_id       uuid        not null,
    password_hash text        not null,
    created_at    timestamptz not null,
    updated_at    timestamptz not null,
    primary key (user_id)
);

create table user_details
(
    user_id               uuid        not null,
    email                 text        not null,
    full_name             text,
    phone_region          text,
    phone_country_code    text,
    phone_national_number text,
    phone_number_e164     text,
    onboard_stage         text        not null,
    is_archived           boolean     not null,
    created_at            timestamptz not null,
    updated_at            timestamptz not null,
    primary key (user_id),
    constraint uq_user_details_email unique (email)
);

create unique index uq_user_details_phone_number
    on user_details (phone_number_e164)
    where is_archived = false;

create table user_action_attempt
(
    action_attempt_id   uuid        not null,
    user_id             uuid        not null,
    action_attempt_type text        not null,
    attempts            int         not null,
    created_at          timestamptz not null,
    updated_at          timestamptz not null,
    primary key (action_attempt_id),
    unique (user_id, action_attempt_type)
);

create table user_otp
(
    otp_id     uuid        not null,
    user_id    uuid        not null,
    otp        text        not null,
    otp_type   text        not null,
    data       jsonb,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    expires_at timestamptz not null,
    primary key (otp_id),
    unique (user_id, otp_type)
);

create table user_token
(
    token_id   uuid        not null,
    user_id    uuid        not null,
    token_type text        not null,
    created_at timestamptz not null,
    expires_at timestamptz not null,
    primary key (token_id)
);

create index idx_user_token_user_id on user_token using hash (user_id);

create table organization_details
(
    organization_id            uuid        not null,
    name                       text        not null,
    slug                       text        not null,
    tagline                    text,
    emails                     jsonb       not null,
    phone_numbers              jsonb       not null,
    organization_stage         text        not null,
    addresses                  jsonb       not null,
    registration_number        text,
    tax_id                      text,
    vat_id                      text,
    image_original_s3_bucket_key   text,
    image_normalized_s3_bucket_key text,
    image_original_file_name       text,
    is_archived                boolean     not null,
    created_at                 timestamptz not null,
    updated_at                 timestamptz not null,
    primary key (organization_id),
    constraint uq_organization_details_slug unique (slug)
);

create table organization_user
(
    organization_id      uuid        not null,
    organization_user_id uuid        not null,
    user_id              uuid        not null,
    user_role            text        not null,
    is_archived          boolean     not null,
    created_at           timestamptz not null,
    updated_at           timestamptz not null,
    primary key (organization_id, organization_user_id),
    constraint fk_organization_user_organization_details
        foreign key (organization_id) references organization_details (organization_id)
        on delete restrict
);

create unique index uq_organization_user_active_user
    on organization_user (organization_id, user_id)
    where is_archived = false;

create unique index uq_organization_user_owner
    on organization_user (organization_id)
    where user_role = 'Owner' and is_archived = false;

CREATE INDEX idx_organization_user_user_id_created_at ON organization_user (user_id, created_at DESC, organization_id);

create table customer
(
    organization_id uuid            not null,
    customer_id     uuid            not null,
    customer_type   text            not null,
    name            text            not null,
    emails          jsonb           not null,
    phone_numbers   jsonb           not null,
    tax_id          text,
    vat_id          text,
    addresses       jsonb           not null,
    language        text            not null,
    is_archived     boolean         not null,
    created_at      timestamptz     not null,
    updated_at      timestamptz     not null,
    primary key (organization_id, customer_id)
);

create unique index uq_customer_name
    on customer (organization_id, customer_type, name)
    where is_archived = false;

create table customer_business_contact
(
    organization_id              uuid        not null,
    customer_id                  uuid        not null,
    customer_business_contact_id uuid        not null,
    full_name                    text        not null,
    role                         text,
    email                        text,
    phone_region                 text,
    phone_country_code           text,
    phone_national_number        text,
    phone_number_e164            text,
    created_at                   timestamptz not null,
    updated_at                   timestamptz not null,
    is_archived                  boolean     not null,
    primary key (organization_id, customer_id, customer_business_contact_id),
    foreign key (organization_id, customer_id)
        references customer (organization_id, customer_id),
    constraint uq_customer_business_contact_full_name
        exclude using btree (organization_id with =, customer_id with =, full_name with =)
        where (is_archived = false)
        deferrable initially immediate
);

create type catalogue_item_status as enum ('Active', 'Inactive');

create table catalogue_item
(
    organization_id                uuid                  not null,
    catalogue_item_id              uuid                  not null,
    name                           text                  not null,
    description                    text,
    image_original_s3_bucket_key   text,
    image_normalized_s3_bucket_key text,
    image_original_file_name       text,
    status                         catalogue_item_status not null,
    is_archived                    boolean               not null,
    created_at                     timestamptz           not null,
    updated_at                     timestamptz           not null,
    primary key (organization_id, catalogue_item_id)
);

create unique index uq_catalogue_item_name
    on catalogue_item (organization_id, name)
    where is_archived = false;

create type catalogue_item_variant_status as enum ('Active', 'Inactive', 'OutOfStock');

create table catalogue_item_variant
(
    organization_id           uuid                          not null,
    catalogue_item_variant_id uuid                          not null,
    catalogue_item_id         uuid                          not null,
    sku                       text,
    label                     text,
    description               text,
    attributes                jsonb                         not null,
    price_amount              numeric,
    price_currency            text,
    selling_unit              jsonb                         not null,
    status                    catalogue_item_variant_status not null,
    is_archived               boolean                       not null,
    created_at                timestamptz                   not null,
    updated_at                timestamptz                   not null,
    primary key (organization_id, catalogue_item_variant_id),
    constraint chk_catalogue_item_variant_price
        check ((price_amount is null) = (price_currency is null)),
    foreign key (organization_id, catalogue_item_id)
        references catalogue_item (organization_id, catalogue_item_id)
        on delete restrict,
    constraint uq_catalogue_item_variant_label
        exclude using btree (organization_id with =, catalogue_item_id with =, label with =)
        where (is_archived = false and label is not null)
        deferrable initially immediate,
    constraint uq_catalogue_item_variant_sku
        exclude using btree (organization_id with =, (lower(sku)) with =)
        where (is_archived = false and sku is not null)
        deferrable initially immediate
);

create index idx_catalogue_item_variant_item
    on catalogue_item_variant (organization_id, catalogue_item_id);

create table waha_user
(
    user_id              text        not null,
    full_name            text        not null,
    waha_user_id         text        not null,
    waha_user_account_id text        not null,
    waha_chat_id         text        not null,
    phone_number         text        not null,
    created_at           timestamptz not null,
    updated_at           timestamptz not null,
    unique (waha_user_id),
    primary key (user_id)
);

CREATE INDEX idx_waha_user_waha_id ON waha_user (waha_user_id);

create table waha_user_activity
(
    user_id                    text        not null,
    last_message_id            text,
    is_waiting_assistant_reply boolean     not null,
    last_update                timestamptz not null,
    primary key (user_id),
    foreign key (user_id) references waha_user (user_id)
);

create table waha_user_message
(
    user_id      text        not null,
    message_id   text        not null,
    message      text        not null,
    is_assistant boolean     not null,
    created_at   timestamptz not null,
    primary key (user_id, message_id),
    foreign key (user_id) references waha_user (user_id)
);

CREATE INDEX idx_waha_user_message_order ON waha_user_message (user_id, created_at DESC);
