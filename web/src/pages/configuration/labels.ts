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
  'charger.chargingCurrent': 'Charging current',
  'charger.chargingCurrent.min': 'Lowest (A)',
  'charger.chargingCurrent.max': 'Highest (A)',
  'charger.chargePointId': 'Charge point ID',
  'charger.connectorId': 'Connector number (OCPP)',
  'battery.type': 'Type',
  'battery.name': 'Name',
  'battery.host': 'IP address',
  'heatPump.type': 'Type',
  'heatPump.name': 'Name',
  'heatPump.host': 'IP address',
  'heatPump.storeSolarHeat': 'Store left-over solar power as hot water',
  'heatPump.storeFromWatts': 'Start with at least (W)',
  'car.type': 'Brand',
  'car.name': 'Name',
  'car.enabled': 'Read the battery level',
  'car.clientId': 'BMW client ID',
  'car.vin': 'Chassis number (VIN)',
  'car.brokerHost': 'BMW server',
  'car.brokerPort': 'BMW server port',
  'settings.strategy': 'What the EMS steers',
  'settings.pollIntervalMs': 'Time between readings (ms)',
  'settings.spareFromWatts': 'Solar power and use count as equal within (W)',
  'settings.peakFromWatts': 'Warn about a new monthly peak above (W)',
  'settings.ocpp': 'Charger connection (OCPP)',
  'settings.ocpp.heartbeatInterval': 'Charger reports in every (s)',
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
  'charger.chargingCurrent': 'Laadstroom',
  'charger.chargingCurrent.min': 'Laagste (A)',
  'charger.chargingCurrent.max': 'Hoogste (A)',
  'charger.chargePointId': 'Laadpunt-ID',
  'charger.connectorId': 'Nummer van de aansluiting (OCPP)',
  'battery.type': 'Type',
  'battery.name': 'Naam',
  'battery.host': 'IP-adres',
  'heatPump.type': 'Type',
  'heatPump.name': 'Naam',
  'heatPump.host': 'IP-adres',
  'heatPump.storeSolarHeat': 'Overtollige zonne-energie opslaan als warm water',
  'heatPump.storeFromWatts': 'Starten vanaf (W)',
  'car.type': 'Merk',
  'car.name': 'Naam',
  'car.enabled': 'Accuniveau uitlezen',
  'car.clientId': 'Client-ID van BMW',
  'car.vin': 'Chassisnummer (VIN)',
  'car.brokerHost': 'Server van BMW',
  'car.brokerPort': 'Poort van de BMW-server',
  'settings.strategy': 'Wat de EMS aanstuurt',
  'settings.pollIntervalMs': 'Tijd tussen metingen (ms)',
  'settings.spareFromWatts': 'Zonne-energie en verbruik gelden als gelijk binnen (W)',
  'settings.peakFromWatts': 'Waarschuw voor een nieuwe maandpiek boven (W)',
  'settings.ocpp': 'Verbinding met de lader (OCPP)',
  'settings.ocpp.heartbeatInterval': 'Lader meldt zich elke (s)',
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
    'settings.spareFromWatts': 'Green from this much to spare, red from this much too little. From 100 to 20000; 1000 is recommended.',
    'settings.peakFromWatts': 'From 1000 to 20000. In Flanders you pay for at least 2500 anyway.',
    'settings.strategy': 'With “Battery only”, charging works at a fixed current, not on solar, and no heat is stored.',
    'settings.ocpp.callTimeoutSeconds': 'From 1 to 30.',
    'charger.chargingCurrent': 'At most 63 A.',
    'heatPump.storeSolarHeat': 'Once the battery is 90% full. The HomeHub must be set to “Modbus control”.',
    'heatPump.storeFromWatts': 'From 500 to 20000; 2000 is recommended.',
    'car.brokerPort': 'From 1 to 65535.',
  },
  nl: {
    'settings.pollIntervalMs': 'Van 250 tot 10000; 5000 is aanbevolen.',
    'settings.spareFromWatts': 'Groen vanaf zoveel over, rood vanaf zoveel te weinig. Van 100 tot 20000; 1000 is aanbevolen.',
    'settings.peakFromWatts': 'Van 1000 tot 20000. In Vlaanderen betaal je sowieso voor minstens 2500.',
    'settings.strategy': 'Met “Alleen de batterij” kan er met een vaste stroom geladen worden, niet op zon, en wordt er geen warmte opgeslagen.',
    'settings.ocpp.callTimeoutSeconds': 'Van 1 tot 30.',
    'charger.chargingCurrent': 'Hoogstens 63 A.',
    'heatPump.storeSolarHeat': 'Zodra de batterij 90% vol is. De HomeHub moet op “Modbus control” staan.',
    'heatPump.storeFromWatts': 'Van 500 tot 20000; 2000 is aanbevolen.',
    'car.brokerPort': 'Van 1 tot 65535.',
  },
};
export const fieldHint = (path: string): string | undefined => hints[language()][path];

const products = {
  P1HomeWizard: 'HomeWizard P1',
  SMA_Sunny_Boy: 'SMA Sunny Boy',
  SMA_Sunny_Boy_Storage: 'SMA Sunny Boy Storage',
  OCPP: 'OCPP',
  DaikinHomeHub: 'Daikin HomeHub',
  BMW: 'BMW',
};
export const valueLabels: Record<'en' | 'nl', Record<string, string>> = {
  en: { ...products, SurplusPriority: 'Charger, then battery, then heat pump', SimpleGridCompensation: 'Battery only' },
  nl: { ...products, SurplusPriority: 'Lader, dan batterij, dan warmtepomp', SimpleGridCompensation: 'Alleen de batterij' },
};
export const valueLabel = (value: string): string => valueLabels[language()][value] ?? value;

/** What is wrong with a field: found by the server, or while reading the form. */
export type ProblemCode = ValidationCode | 'not_a_number';
export const problemText = (code: ProblemCode): string => texts().problems[code];
export const kindTitle = (kind: DeviceKind): string => texts().deviceKinds[kind];
