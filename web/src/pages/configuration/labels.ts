import { language, texts } from '../../i18n';
import type { DeviceKind, ValidationCode } from '../../wire';

// Readable names for the configuration's fields, by their path in the server's schema. A field that
// is missing here, because it is new on the server, is shown by its technical name.
const en = {
  'grid.type': 'Type',
  'grid.host': 'IP address',
  'solar.type': 'Type',
  'solar.name': 'Name',
  'solar.host': 'IP address',
  'charger.type': 'Type',
  'charger.name': 'Name',
  'charger.host': 'IP address (Webasto)',
  'charger.chargingCurrent': 'Charging current',
  'charger.chargingCurrent.min': 'Lowest (A)',
  'charger.chargingCurrent.max': 'Highest (A)',
  'charger.chargePointId': 'Charge point ID (OCPP)',
  'charger.connectorId': 'Connector number (OCPP)',
  'battery.type': 'Type',
  'battery.name': 'Name',
  'battery.host': 'IP address',
  'heatPump.type': 'Type',
  'heatPump.name': 'Name',
  'heatPump.host': 'IP address',
  'car.type': 'Brand',
  'car.name': 'Name',
  'car.enabled': 'Read the battery level',
  'car.clientId': 'BMW client ID',
  'car.vin': 'Chassis number (VIN)',
  'car.brokerHost': 'BMW server',
  'car.brokerPort': 'BMW server port',
  'settings.strategy': 'What the EMS steers',
  'settings.pollIntervalMs': 'Time between readings (ms)',
  'settings.ocpp': 'OCPP charger',
  'settings.ocpp.enabled': 'Enabled',
  'settings.ocpp.heartbeatInterval': 'Charger reports in every (s)',
  'settings.ocpp.connectionTimeout': 'Connection timeout',
  'settings.ocpp.callTimeoutSeconds': 'Wait for an answer at most (s)',
  'settings.ocpp.acceptUnknownChargePoints': 'Accept any charger',
  'settings.ocpp.acceptUnknownIdTags': 'Any charge card may charge',
  'settings.ocpp.autoProbeOnBoot': 'Check what the charger can do when it starts',
};

const nl: Record<keyof typeof en, string> = {
  'grid.type': 'Type',
  'grid.host': 'IP-adres',
  'solar.type': 'Type',
  'solar.name': 'Naam',
  'solar.host': 'IP-adres',
  'charger.type': 'Type',
  'charger.name': 'Naam',
  'charger.host': 'IP-adres (Webasto)',
  'charger.chargingCurrent': 'Laadstroom',
  'charger.chargingCurrent.min': 'Laagste (A)',
  'charger.chargingCurrent.max': 'Hoogste (A)',
  'charger.chargePointId': 'Laadpunt-ID (OCPP)',
  'charger.connectorId': 'Nummer van de aansluiting (OCPP)',
  'battery.type': 'Type',
  'battery.name': 'Naam',
  'battery.host': 'IP-adres',
  'heatPump.type': 'Type',
  'heatPump.name': 'Naam',
  'heatPump.host': 'IP-adres',
  'car.type': 'Merk',
  'car.name': 'Naam',
  'car.enabled': 'Accuniveau uitlezen',
  'car.clientId': 'Client-ID van BMW',
  'car.vin': 'Chassisnummer (VIN)',
  'car.brokerHost': 'Server van BMW',
  'car.brokerPort': 'Poort van de BMW-server',
  'settings.strategy': 'Wat de EMS aanstuurt',
  'settings.pollIntervalMs': 'Tijd tussen metingen (ms)',
  'settings.ocpp': 'OCPP-lader',
  'settings.ocpp.enabled': 'Ingeschakeld',
  'settings.ocpp.heartbeatInterval': 'Lader meldt zich elke (s)',
  'settings.ocpp.connectionTimeout': 'Verbindingstime-out',
  'settings.ocpp.callTimeoutSeconds': 'Hoogstens wachten op antwoord (s)',
  'settings.ocpp.acceptUnknownChargePoints': 'Elke lader toelaten',
  'settings.ocpp.acceptUnknownIdTags': 'Elke laadpas mag laden',
  'settings.ocpp.autoProbeOnBoot': 'Bij het opstarten nagaan wat de lader kan',
};
export const labels: Record<'en' | 'nl', Record<string, string>> = { en, nl };
export const fieldLabel = (path: string): string => labels[language()][path] ?? path.slice(path.lastIndexOf('.') + 1);

const hints: Record<'en' | 'nl', Record<string, string>> = {
  en: {
    'settings.pollIntervalMs': 'From 250 to 10000; 5000 is recommended.',
    'settings.strategy': 'With “Battery only”, charging works at a fixed current, not on solar.',
    'settings.ocpp.callTimeoutSeconds': 'From 1 to 30.',
    'charger.chargingCurrent': 'At most 63 A.',
    'car.brokerPort': 'From 1 to 65535.',
  },
  nl: {
    'settings.pollIntervalMs': 'Van 250 tot 10000; 5000 is aanbevolen.',
    'settings.strategy': 'Met “Alleen de batterij” kan er met een vaste stroom geladen worden, niet op zon.',
    'settings.ocpp.callTimeoutSeconds': 'Van 1 tot 30.',
    'charger.chargingCurrent': 'Hoogstens 63 A.',
    'car.brokerPort': 'Van 1 tot 65535.',
  },
};
export const fieldHint = (path: string): string | undefined => hints[language()][path];

const products = {
  P1HomeWizard: 'HomeWizard P1',
  SMA_Sunny_Boy: 'SMA Sunny Boy',
  SMA_Sunny_Boy_Storage: 'SMA Sunny Boy Storage',
  WebastoUnite: 'Webasto Unite',
  OCPP: 'OCPP',
  DaikinHomeHub: 'Daikin HomeHub',
  BMW: 'BMW',
};
export const valueLabels: Record<'en' | 'nl', Record<string, string>> = {
  en: { ...products, SurplusPriority: 'Heat pump, then charger, then battery', SimpleGridCompensation: 'Battery only' },
  nl: { ...products, SurplusPriority: 'Warmtepomp, dan lader, dan batterij', SimpleGridCompensation: 'Alleen de batterij' },
};
export const valueLabel = (value: string): string => valueLabels[language()][value] ?? value;

/** What is wrong with a field: found by the server, or while reading the form. */
export type ProblemCode = ValidationCode | 'not_a_number';
export const problemText = (code: ProblemCode): string => texts().problems[code];
export const kindTitle = (kind: DeviceKind): string => texts().deviceKinds[kind];
