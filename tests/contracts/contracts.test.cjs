const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const path = require('node:path');
const YAML = require('yaml');
const Ajv4 = require('ajv-v6');
const Ajv2020 = require('ajv/dist/2020').default;
const addFormats = require('ajv-formats');

const root = path.resolve(__dirname, '../../contracts');
const read = file => readFileSync(path.join(root, file), 'utf8');
const json = file => JSON.parse(read(file));
const types = ['BookingConfirmed', 'PaymentSucceeded', 'PaymentFailed', 'TicketIssued', 'EventPublished', 'EventClosed'];
const schemaURL = 'https://spec.openapis.org/oas/3.0/schema/2024-10-18';

function checkReferences(value, document) {
  if (!value || typeof value !== 'object') return;
  if (typeof value.$ref === 'string') {
    assert.ok(value.$ref.startsWith('#/'), 'Référence locale attendue : ' + value.$ref);
    let target = document;
    for (const key of value.$ref.slice(2).split('/')) {
      target = target?.[key.replace(/~1/g, '/').replace(/~0/g, '~')];
    }
    assert.ok(target, 'Référence introuvable : ' + value.$ref);
  }
  Object.values(value).forEach(child => checkReferences(child, document));
}

test('OpenAPI 3.0.3 : cinq documents, opérations et références', async () => {
  let schema;
  if (process.env.OPENAPI_SCHEMA_FILE) {
    schema = JSON.parse(readFileSync(process.env.OPENAPI_SCHEMA_FILE, 'utf8'));
  } else {
    const response = await fetch(schemaURL, { signal: AbortSignal.timeout(30000) });
    assert.ok(response.ok, 'Téléchargement du schéma OpenAPI : ' + response.status);
    schema = await response.json();
  }
  assert.equal(schema.id, schemaURL);
  const ajv = new Ajv4({ schemaId: 'id', allErrors: true, meta: false });
  ajv.addMetaSchema(require('ajv-v6/lib/refs/json-schema-draft-04.json'));
  const validate = ajv.compile(schema);
  for (const service of ['customer', 'event', 'booking', 'payment', 'ticket']) {
    const doc = YAML.parse(read('openapi/' + service + '.yaml'));
    assert.equal(doc.openapi, '3.0.3');
    assert.ok(validate(doc), service + ': ' + ajv.errorsText(validate.errors));
    checkReferences(doc, doc);
    for (const [route, item] of Object.entries(doc.paths)) {
      for (const method of ['get', 'post', 'put', 'delete', 'patch']) {
        if (!item[method]) continue;
        const params = [...(item.parameters || []), ...(item[method].parameters || [])];
        const placeholders = Array.from(route.matchAll(/\{([^}]+)\}/g), m => m[1]).sort();
        assert.deepEqual(params.filter(p => p.in === 'path').map(p => p.name).sort(), placeholders, route);
        for (const security of item[method].security || doc.security || []) {
          for (const name of Object.keys(security)) assert.ok(doc.components.securitySchemes[name], name);
        }
      }
    }
    if (service === 'event') {
      const proposed = structuredClone(doc);
      const operation = proposed.paths['/api/v1/events'].get;
      Object.assign(operation, { parameters: operation['x-cible'].parameters, responses: operation['x-cible'].responses });
      assert.ok(validate(proposed), ajv.errorsText(validate.errors));
    }
  }
});

test('JSON Schema 2020-12 : enveloppe, messages et ruptures de compatibilité', () => {
  const ajv = new Ajv2020({ allErrors: true });
  addFormats(ajv);
  const base = 'https://ticketflow.example/contracts/events/';
  for (const name of ['envelope', ...types]) {
    const file = name + '.schema.json';
    const schema = json('events/' + file);
    assert.equal(schema.$schema, 'https://json-schema.org/draft/2020-12/schema');
    assert.ok(ajv.validateSchema(schema), ajv.errorsText(ajv.errors));
    ajv.addSchema(schema, base + file);
  }
  // --- Vérification des fichiers d'exemples existants ---
  const sample = json('examples/BookingConfirmed.example.json');
  const failed = json('examples/PaymentFailed.example.json');

  // BookingConfirmed.example.json
  const validateBookingConfirmed = ajv.getSchema(base + 'BookingConfirmed.schema.json');
  assert.ok(validateBookingConfirmed(sample), 'BookingConfirmed.example.json: ' + ajv.errorsText(validateBookingConfirmed.errors));
  assert.equal(sample.aggregateId, sample.payload.bookingId, 'BookingConfirmed: aggregateId doit être le bookingId');
  assert.ok(sample.payload.quantity >= 1 && sample.payload.quantity <= 10, 'BookingConfirmed: quantity hors bornes');

  // PaymentFailed.example.json
  const validateFailed = ajv.getSchema(base + 'PaymentFailed.schema.json');
  assert.ok(validateFailed(failed), 'PaymentFailed.example.json: ' + ajv.errorsText(validateFailed.errors));
  assert.equal(failed.aggregateId, failed.payload.paymentId, 'PaymentFailed: aggregateId doit être le paymentId');
  for (const field of ['bookingId', 'paymentId']) {
    const incomplete = structuredClone(failed);
    delete incomplete.payload[field];
    assert.equal(validateFailed(incomplete), false, 'PaymentFailed accepte un message sans ' + field);
  }

  // --- Vérification des nouveaux fichiers d'exemples TF-011 ---
  const paymentSucceeded = json('examples/PaymentSucceeded.example.json');
  const validatePaymentSucceeded = ajv.getSchema(base + 'PaymentSucceeded.schema.json');
  assert.ok(validatePaymentSucceeded(paymentSucceeded), 'PaymentSucceeded.example.json: ' + ajv.errorsText(validatePaymentSucceeded.errors));
  assert.equal(paymentSucceeded.aggregateId, paymentSucceeded.payload.paymentId, 'PaymentSucceeded: aggregateId doit être le paymentId');
  assert.equal(paymentSucceeded.eventType, 'PaymentSucceeded');

  const ticketIssued = json('examples/TicketIssued.example.json');
  const validateTicketIssued = ajv.getSchema(base + 'TicketIssued.schema.json');
  assert.ok(validateTicketIssued(ticketIssued), 'TicketIssued.example.json: ' + ajv.errorsText(validateTicketIssued.errors));
  assert.equal(ticketIssued.aggregateId, ticketIssued.payload.ticketId, 'TicketIssued: aggregateId doit être le ticketId');
  assert.equal(ticketIssued.eventType, 'TicketIssued');
  assert.ok(ticketIssued.payload.customerId >= 1, 'TicketIssued: customerId doit être >= 1');

  const eventPublished = json('examples/EventPublished.example.json');
  const validateEventPublished = ajv.getSchema(base + 'EventPublished.schema.json');
  assert.ok(validateEventPublished(eventPublished), 'EventPublished.example.json: ' + ajv.errorsText(validateEventPublished.errors));
  assert.equal(eventPublished.aggregateId, eventPublished.payload.eventId, 'EventPublished: aggregateId doit être l\'eventId');
  assert.equal(eventPublished.eventType, 'EventPublished');

  const eventClosed = json('examples/EventClosed.example.json');
  const validateEventClosed = ajv.getSchema(base + 'EventClosed.schema.json');
  assert.ok(validateEventClosed(eventClosed), 'EventClosed.example.json: ' + ajv.errorsText(validateEventClosed.errors));
  assert.equal(eventClosed.aggregateId, eventClosed.payload.eventId, 'EventClosed: aggregateId doit être l\'eventId');
  assert.equal(eventClosed.eventType, 'EventClosed');

  // Cohérence inter-fixtures : même correlationId = même saga
  assert.equal(paymentSucceeded.payload.bookingId, sample.payload.bookingId,
    'PaymentSucceeded et BookingConfirmed doivent référencer le même bookingId dans les fixtures de démonstration');
  assert.equal(ticketIssued.payload.bookingId, sample.payload.bookingId,
    'TicketIssued et BookingConfirmed doivent référencer le même bookingId dans les fixtures de démonstration');
  assert.equal(eventPublished.aggregateId, ticketIssued.payload.eventId,
    'L\'eventId de TicketIssued doit correspondre à l\'événement publié');
  assert.equal(eventPublished.aggregateId, eventClosed.aggregateId,
    'EventPublished et EventClosed doivent avoir le même aggregateId (même événement)');

  // --- Tests de rupture pour chaque type d'événement ---
  const { bookingId, customerId, eventId } = sample.payload;
  const paymentId = paymentSucceeded.payload.paymentId;
  const ticketId = ticketIssued.payload.ticketId;

  const fixtures = {
    BookingConfirmed: [bookingId, sample.payload],
    PaymentSucceeded: [paymentId, { paymentId, bookingId }],
    PaymentFailed: [failed.aggregateId, failed.payload],
    TicketIssued: [ticketId, { ticketId, bookingId, customerId, eventId }],
    EventPublished: [eventId, { eventId }],
    EventClosed: [eventId, { eventId }]
  };

  for (const type of types) {
    const validate = ajv.getSchema(base + type + '.schema.json');
    const [aggregateId, payload] = fixtures[type];
    const message = { ...sample, eventType: type, aggregateId, payload };

    // Message valide
    assert.ok(validate(message), type + ': message valide rejeté — ' + ajv.errorsText(validate.errors));

    // Champ futur ignoré (compatibilité ascendante)
    assert.ok(validate({ ...message, payload: { ...payload, futureField: true } }),
      type + ': doit accepter un champ inconnu dans le payload (compatibilité ascendante)');

    // Champs obligatoires de l'enveloppe manquants
    for (const key of ['eventId', 'eventType', 'version', 'occurredAtUtc', 'aggregateId', 'correlationId', 'payload']) {
      const broken = { ...message };
      delete broken[key];
      assert.equal(validate(broken), false, type + ' accepte un message sans champ obligatoire : ' + key);
    }

    // Mutations invalides de l'enveloppe
    for (const change of [
      { version: 2 },
      { eventType: 'Unknown' },
      { correlationId: 'not-a-uuid' },
      { occurredAtUtc: '2026-01-31T11:15:30+01:00' }, // timezone offset interdit (doit finir par Z)
      { payload: {} }
    ]) {
      assert.equal(validate({ ...message, ...change }), false,
        type + ' accepte une mutation invalide : ' + JSON.stringify(change));
    }
  }

  // --- Version Kafka incompatible détectée avant traitement ---
  const validateEnvelope = ajv.getSchema(base + 'envelope.schema.json');
  const incompatibleVersion = { ...sample, version: 99 };
  assert.equal(validateEnvelope(incompatibleVersion), false,
    'Enveloppe doit rejeter version != 1 (incompatibilité Kafka détectée avant traitement)');
});
