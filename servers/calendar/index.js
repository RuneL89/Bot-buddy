import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { fail, hostRequest, text } from '../tasks/host-client.js';

const server = new McpServer({ name: 'botbuddy-calendar', version: '0.1.0' });
const localZone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';

// googleapis 190 takes ~12s to import; loading it eagerly blew past the MCP
// handshake timeout and the server was reported as failed to connect.
let googleModule = null;
async function googleLib() {
  googleModule ??= await import('googleapis');
  return googleModule.google;
}

async function calendarFor(account) {
  const google = await googleLib();
  const data = await hostRequest(`/internal/google/token?account=${encodeURIComponent(account ?? '')}`);
  const auth = new google.auth.OAuth2();
  auth.setCredentials({ access_token: data.accessToken });
  return { calendar: google.calendar({ version: 'v3', auth }), email: data.email };
}

function summarize(event) {
  return {
    id: event.id,
    summary: event.summary,
    start: event.start?.dateTime ?? event.start?.date,
    end: event.end?.dateTime ?? event.end?.date,
    location: event.location,
    attendees: (event.attendees ?? []).map((a) => ({ email: a.email, status: a.responseStatus })),
    htmlLink: event.htmlLink,
    status: event.status,
  };
}

server.tool(
  'list_events',
  'List calendar events in a time range.',
  {
    time_min: z.string().describe('ISO start, e.g. 2026-11-26T00:00:00Z'),
    time_max: z.string().describe('ISO end'),
    max_results: z.number().min(1).max(100).default(25),
    account: z.string().optional(),
  },
  async ({ time_min, time_max, max_results, account }) => {
    try {
      const { calendar, email } = await calendarFor(account);
      const result = await calendar.events.list({
        calendarId: 'primary',
        timeMin: time_min,
        timeMax: time_max,
        singleEvents: true,
        orderBy: 'startTime',
        maxResults: max_results,
      });
      return text({
        account: email,
        timezone: localZone,
        events: (result.data.items ?? []).map(summarize),
      });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'freebusy',
  'Check free/busy between two times.',
  {
    time_min: z.string(),
    time_max: z.string(),
    account: z.string().optional(),
  },
  async ({ time_min, time_max, account }) => {
    try {
      const { calendar, email } = await calendarFor(account);
      const result = await calendar.freebusy.query({
        requestBody: {
          timeMin: time_min,
          timeMax: time_max,
          items: [{ id: 'primary' }],
        },
      });
      return text({ account: email, busy: result.data.calendars?.primary?.busy ?? [] });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'create_event',
  'Create a calendar event. Events that invite other people require approval.',
  {
    summary: z.string(),
    start: z.string().describe('ISO date-time'),
    end: z.string().describe('ISO date-time'),
    description: z.string().optional(),
    location: z.string().optional(),
    attendees: z.array(z.string()).optional(),
    account: z.string().optional(),
  },
  async ({ summary, start, end, description, location, attendees, account }) => {
    try {
      const { calendar, email } = await calendarFor(account);
      const result = await calendar.events.insert({
        calendarId: 'primary',
        requestBody: {
          summary,
          description,
          location,
          start: { dateTime: start, timeZone: localZone },
          end: { dateTime: end, timeZone: localZone },
          attendees: (attendees ?? []).map((value) => ({ email: value })),
        },
      });
      return text({ account: email, event: summarize(result.data) });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'update_event',
  'Update an existing event.',
  {
    event_id: z.string(),
    summary: z.string().optional(),
    start: z.string().optional(),
    end: z.string().optional(),
    description: z.string().optional(),
    location: z.string().optional(),
    attendees: z.array(z.string()).optional(),
    account: z.string().optional(),
  },
  async ({ event_id, summary, start, end, description, location, attendees, account }) => {
    try {
      const { calendar, email } = await calendarFor(account);
      const patch = {
        ...(summary !== undefined ? { summary } : {}),
        ...(description !== undefined ? { description } : {}),
        ...(location !== undefined ? { location } : {}),
        ...(start ? { start: { dateTime: start, timeZone: localZone } } : {}),
        ...(end ? { end: { dateTime: end, timeZone: localZone } } : {}),
        ...(attendees ? { attendees: attendees.map((value) => ({ email: value })) } : {}),
      };
      const result = await calendar.events.patch({
        calendarId: 'primary',
        eventId: event_id,
        requestBody: patch,
      });
      return text({ account: email, event: summarize(result.data) });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'respond',
  'Respond to a calendar invitation (accepted/declined/tentative).',
  {
    event_id: z.string(),
    response: z.enum(['accepted', 'declined', 'tentative']),
    account: z.string().optional(),
  },
  async ({ event_id, response, account }) => {
    try {
      const { calendar, email } = await calendarFor(account);
      const event = await calendar.events.get({ calendarId: 'primary', eventId: event_id });
      const attendees = (event.data.attendees ?? []).map((attendee) =>
        attendee.email?.toLowerCase() === email.toLowerCase()
          ? { ...attendee, responseStatus: response }
          : attendee,
      );
      const result = await calendar.events.patch({
        calendarId: 'primary',
        eventId: event_id,
        requestBody: { attendees },
      });
      return text({ account: email, event: summarize(result.data) });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool(
  'delete_event',
  'Delete a calendar event. Requires approval.',
  { event_id: z.string(), account: z.string().optional() },
  async ({ event_id, account }) => {
    try {
      const { calendar } = await calendarFor(account);
      await calendar.events.delete({ calendarId: 'primary', eventId: event_id });
      return text({ deleted: event_id });
    } catch (error) {
      return fail(String(error));
    }
  },
);

server.tool('list_calendars', 'List available calendars.', { account: z.string().optional() }, async ({ account }) => {
  try {
    const { calendar, email } = await calendarFor(account);
    const result = await calendar.calendarList.list();
    return text({
      account: email,
      calendars: (result.data.items ?? []).map((item) => ({
        id: item.id,
        summary: item.summary,
        primary: item.primary,
        timeZone: item.timeZone,
      })),
    });
  } catch (error) {
    return fail(String(error));
  }
});

await server.connect(new StdioServerTransport());
