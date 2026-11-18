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
  const sample = json('examples/BookingConfirmed.example.json');
  const failed = json('examples/PaymentFailed.example.json');
  const validateFailed = ajv.getSchema(base + 'PaymentFailed.schema.json');
  assert.ok(validateFailed(failed), ajv.errorsText(validateFailed.errors));
  assert.equal(failed.aggregateId, failed.payload.paymentId);
  for (const field of ['bookingId', 'paymentId']) {
    const incomplete = structuredClone(failed);
    delete incomplete.payload[field];
    assert.equal(validateFailed(incomplete), false, 'PaymentFailed accepte un message sans ' + field);
  }
  const { bookingId, customerId, eventId } = sample.payload;
  const paymentId = '00000000-0000-4000-8000-000000000005';
  const ticketId = '00000000-0000-4000-8000-000000000006';
  const fixtures = {
    BookingConfirmed: [bookingId, sample.payload],
    PaymentSucceeded: [paymentId, { paymentId, bookingId }],
    PaymentFailed: [failed.aggregateId, failed.payload],
    TicketIssued: [ticketId, { ticketId, bookingId, customerId, eventId }],
    EventPublished: [eventId, { eventId }],
    EventClosed: [eventId, { eventId }]
  };
  assert.equal(sample.aggregateId, bookingId);
  assert.ok(ajv.getSchema(base + 'BookingConfirmed.schema.json')(sample));
  for (const type of types) {
    const validate = ajv.getSchema(base + type + '.schema.json');
    const [aggregateId, payload] = fixtures[type];
    const message = { ...sample, eventType: type, aggregateId, payload };
    assert.ok(validate(message), type + ': ' + ajv.errorsText(validate.errors));
    assert.ok(validate({ ...message, payload: { ...payload, futureField: true } }), type);
    for (const key of ['eventId', 'eventType', 'version', 'occurredAtUtc', 'aggregateId', 'correlationId', 'payload']) {
      const broken = { ...message };
      delete broken[key];
      assert.equal(validate(broken), false, type + ' accepte un message sans ' + key);
    }
    for (const change of [{ version: 2 }, { eventType: 'Unknown' }, { correlationId: 'invalid' },
                          { occurredAtUtc: '2026-01-31T11:15:30+01:00' }, { payload: {} }]) {
      assert.equal(validate({ ...message, ...change }), false, type + ' accepte ' + JSON.stringify(change));
    }
  }
});
