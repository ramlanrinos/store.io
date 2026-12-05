import { render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import StatusPage from "../src/StatusPage";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });
afterEach(() => vi.unstubAllGlobals());

describe("StatusPage", () => {
  it("shows all five services", async () => {
    vi.stubGlobal("fetch", vi.fn(async () =>
      json({ services: { auth: "UP", catalog: "UP", cart: "UP", order: "UP", payment: "UP" } })));
    render(<StatusPage />);
    expect(await screen.findByText("auth")).toBeInTheDocument();
    expect(screen.getAllByText("UP")).toHaveLength(5);
  });

  it("marks a DOWN service", async () => {
    vi.stubGlobal("fetch", vi.fn(async () =>
      json({ services: { auth: "UP", catalog: "DOWN", cart: "UP", order: "UP", payment: "UP" } })));
    render(<StatusPage />);
    expect(await screen.findByText("DOWN")).toBeInTheDocument();
    expect(screen.getAllByText("UP")).toHaveLength(4);
  });

  it("shows an error when the BFF fails", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => json({}, 502)));
    render(<StatusPage />);
    expect(await screen.findByRole("alert")).toHaveTextContent("BFF unreachable");
  });

  it("calls the relative BFF path", async () => {
    const fetchMock = vi.fn(async () => json({ services: {} }));
    vi.stubGlobal("fetch", fetchMock);
    render(<StatusPage />);
    await screen.findByText("System status");
    expect(fetchMock).toHaveBeenCalledWith("/bff/status");
  });
});
