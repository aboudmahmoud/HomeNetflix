import createClient, { type Middleware } from "openapi-fetch";
import type { components, paths } from "./schema";

/**
 * Typed client for the Nexus API, generated from shared/api/openapi.json (`npm run api`).
 */
export const api = createClient<paths>({ baseUrl: "" });

export type Schemas = components["schemas"];

/** RFC 9457 problem returned by the server, with its stable machine-readable code. */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

const throwOnError: Middleware = {
  async onResponse({ response }) {
    if (response.ok) return response;
    let code = `HTTP_${response.status}`;
    let message = response.statusText || "Request failed";
    try {
      const problem = (await response.clone().json()) as { code?: string; detail?: string };
      code = problem.code ?? code;
      message = problem.detail ?? message;
    } catch {
      // not JSON
    }
    throw new ApiError(response.status, code, message);
  },
};
api.use(throwOnError);

/** Unwraps an openapi-fetch result (errors are already thrown by the middleware). */
export async function data<T>(promise: Promise<{ data?: T }>): Promise<T> {
  const result = await promise;
  return result.data as T;
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return "Something went wrong.";
}
