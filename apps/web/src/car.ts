import {
  findOutings,
  getVehicleCharges,
  getVehicleDays,
  getVehicleSpan,
  readVehicleMonths,
  type Outing,
} from '@/data/vehicle'
import {
  pairChargePayments,
  readVehicleExpenses,
  type ChargePayment,
  type VehicleExpense,
} from '@/data/vehicle-costs'
import { readPlaces, readTripIds, readTripRecords } from '@/data/store'
import { getMoments } from '@/moments'
import { getPlaceKindGroup, type Place, type VehicleCharge } from '@hyoban/data-spec'

// What the car recorded, for the year review's driving and the trip list's outings: the
// days driven, from the records in data/zeekr, and the outings found in them against the
// trips and the shown Moments; and what it cost, from the ledger's public bills.

export interface CarSummary {
  days: Map<string, number>
  /** None for a site without a car's records (data/zeekr). */
  span: { start: string; end: string } | undefined
  /** Every charge, oldest first. */
  charges: VehicleCharge[]
  /** The car's public bills, oldest first, each whole on the day it was paid. */
  expenses: VehicleExpense[]
  /** Each fast charge paired with its payment over the whole ledger, oldest first. */
  chargePayments: ChargePayment[]
  outings: Outing[]
}

let summaryPromise: Promise<CarSummary> | undefined

export function getCarSummary() {
  summaryPromise ??= loadCarSummary()
  return summaryPromise
}

async function loadCarSummary(): Promise<CarSummary> {
  const months = readVehicleMonths()
  const days = getVehicleDays(months)
  const charges = getVehicleCharges(months)
  const ids = readTripIds()
  // A planned trip isn't one taken: the days it spans may still be outings.
  const trips = readTripRecords()
    .filter((record) => !record.planned)
    .map(({ end, id, start, title }) => ({
      end,
      id: ids.get(id) ?? id,
      start,
      title,
    }))
  const places = readPlaces()
  const moments = (await getMoments()).map((moment) => ({
    dateKey: moment.dateKey,
    locations: moment.locations.map((location) => toOutingLocation(places[location.id]!)),
  }))

  const expenses = readVehicleExpenses()

  return {
    chargePayments: pairChargePayments(charges, expenses),
    charges,
    days: new Map(days.map((day) => [day.date, day.distanceMeters])),
    expenses,
    outings: findOutings(days, charges, trips, moments),
    span: getVehicleSpan(months, days),
  }
}

/** Whether a kind of place is somewhere to go in its own right, not just in a city: a sight, a town, an area. */
function isSight(kind: Place['kind']) {
  return (
    kind === 'town' ||
    kind === 'region' ||
    (kind !== undefined && getPlaceKindGroup(kind) === 'scenic')
  )
}

/** A place as the city it's in, `南京` for a restaurant there, and its name if it's a sight. */
function toOutingLocation(place: Place) {
  const city =
    place.kind === 'city' || !place.division
      ? place.name
      : (place.division.city ?? place.division.province).replace(/市$/, '')

  return isSight(place.kind) && place.name !== city ? { city, sight: place.name } : { city }
}

const kilometerFormatter = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 0 })

/** `3,516 km`. */
export function formatKilometers(meters: number) {
  return `${kilometerFormatter.format(meters / 1000)} km`
}
