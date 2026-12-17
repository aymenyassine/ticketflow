const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const path = require('node:path');
const Ajv = require('ajv');
const addFormats = require('ajv-formats');
const YAML = require('yaml');

const root = path.resolve(__dirname, '../..');
const operations = [
  { service: 'booking', method: 'post', route: '/api/v1/bookings', status: 201 },
  { service: 'customer', method: 'get', route: '/api/v1/customers/me', status: 200 },
  { service: 'event', method: 'get', route: '/api/v1/events', status: 200 }
];

for (const { service, method, route, status } of operations) {
  test(service + ' — ' + method.toUpperCase() + ' ' + route + ' (' + status + ')', () => {
    const contract = YAML.parse(readFileSync(path.join(root, 'contracts/openapi', service + '.yaml'), 'utf8'));
    const response = JSON.parse(readFileSync(path.join(root, 'services', service + '-service',
      'target', service + '-contract-response.json'), 'utf8'));
    if (service === 'event') assert.ok(Array.isArray(response.content) && response.content.length > 0,
        'Page de catalogue vide');

    const schema = contract.paths[route][method].responses[status].content['application/json'].schema;
    const ajv = new Ajv({ allErrors: true, strictRequired: true });
    addFormats(ajv);
    ajv.addKeyword('components'); // Conserver la racine des références OpenAPI locales.
    const validate = ajv.compile({ ...schema, components: contract.components });
    assert.ok(validate(response), service + ': ' + ajv.errorsText(validate.errors));
  });
}
