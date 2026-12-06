-- Local copy of the product catalog, fed by products.v1.
create table known_products (
    product_id  uuid    primary key,
    active      boolean not null,
    revision    bigint  not null
);

-- Stock per product.
create table stock_items (
    product_id  uuid                     primary key,
    available   bigint                   not null check (available >= 0),
    reserved    bigint                   not null check (reserved >= 0),
    version     bigint                   not null,
    updated_at  timestamp with time zone not null
);

-- One reservation per order (the checkout saga's inventory step).
create table reservations (
    order_id              uuid                     primary key,
    status                varchar(20)              not null,
    reject_reason         varchar(40),
    rejected_product_ids  jsonb,
    version               bigint                   not null,
    created_at            timestamp with time zone not null,
    updated_at            timestamp with time zone not null,
    constraint ck_reservations_status check (status in ('RESERVED', 'REJECTED', 'COMMITTED', 'RELEASED'))
);

create table reservation_items (
    order_id    uuid    not null references reservations (order_id),
    product_id  uuid    not null,
    quantity    integer not null check (quantity > 0),
    primary key (order_id, product_id)
);

-- Idempotent consumer: IDs of events already handled.
create table processed_events (
    event_id      uuid                     primary key,
    event_type    varchar(200)             not null,
    processed_at  timestamp with time zone not null
);

create index ix_processed_events_processed_at on processed_events (processed_at);

-- Transactional outbox: events saved with the change that caused them, then relayed to Kafka.
create table outbox_messages (
    id            uuid                     primary key,
    topic         varchar(200)             not null,
    message_key   varchar(200)             not null,
    event_type    varchar(200)             not null,
    payload       jsonb                    not null,
    created_at    timestamp with time zone not null,
    published_at  timestamp with time zone,
    attempts      integer                  not null default 0
);

create index ix_outbox_pending on outbox_messages (created_at, id) where published_at is null;
create index ix_outbox_published on outbox_messages (published_at) where published_at is not null;
