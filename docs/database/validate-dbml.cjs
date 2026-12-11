// npm install --prefix scratch/dbml-validation --no-audit --no-fund @dbml/core@11.0.1
// node docs/database/validate-dbml.cjs
const fs = require('node:fs');
const path = require('node:path');
const { Parser, ModelExporter } = require('../../scratch/dbml-validation/node_modules/@dbml/core');
const root = __dirname;
const source = fs.readFileSync(path.join(root, 'hotel-management.dbml'), 'utf8');
const model = new Parser().parse(source, 'dbmlv2');
const sql = ModelExporter.export(model, 'mysql');
fs.writeFileSync(path.join(root, 'hotel-management.mysql.sql'),
  '-- FULL TARGET SCHEMA; MySQL >= 8.0.16, utf8mb4, InnoDB.\n' +
  '-- Use an EMPTY database. Not a Flyway migration for the existing backend.\n' +
  '-- Generated from hotel-management.dbml with @dbml/core 11.0.1.\n\n' +
  'SET NAMES utf8mb4;\n\n' + sql, 'utf8');
const schemas = model.schemas;
const summary = {
  parser: '@dbml/core 11.0.1 / dbmlv2',
  tables: schemas.reduce((n, s) => n + s.tables.length, 0),
  foreign_keys: schemas.reduce((n, s) => n + s.refs.length, 0),
  checks: (sql.match(/CONSTRAINT[^\n]+CHECK/g) || []).length,
  mysql_export: 'OK',
};
fs.writeFileSync(path.join(root, 'validation.json'), JSON.stringify(summary, null, 2) + '\n');
console.log(JSON.stringify(summary, null, 2));
