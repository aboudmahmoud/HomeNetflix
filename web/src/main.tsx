import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { Navigate, RouterProvider, createBrowserRouter } from "react-router";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import "./index.css";
import { ApiError } from "./api/client";
import { useSystemInfo } from "./api/queries";
import { Layout } from "./components/Layout";
import { Spinner, ErrorBox } from "./components/ui";
import { BrowsePage, HomePage, SearchPage } from "./pages/BrowsePages";
import { TitlePage } from "./pages/TitlePage";
import { LibrariesPage } from "./pages/LibrariesPage";
import { PlayerPage } from "./pages/PlayerPage";
import { FolderPage } from "./pages/FolderPage";

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      retry: (count, error) => !(error instanceof ApiError && error.status < 500) && count < 2,
    },
  },
});

/** Renders the app shell once the server answers. There is no sign-in. */
function Shell() {
  const info = useSystemInfo();
  if (info.isLoading) return <Spinner label="Connecting to your server" />;
  if (info.error) {
    return (
      <div className="mx-auto max-w-md p-24">
        <ErrorBox message="Cannot reach the Nexus server. Is it running?" />
      </div>
    );
  }
  return <Layout />;
}

const router = createBrowserRouter([
  { path: "/watch/:id", element: <PlayerPage /> },
  {
    path: "/",
    element: <Shell />,
    children: [
      { index: true, element: <HomePage /> },
      { path: "movies", element: <BrowsePage key="movies" title="Movies" type="MOVIE" /> },
      { path: "shows", element: <FolderPage key="shows" title="TV Shows" kind="SHOWS" /> },
      { path: "anime", element: <FolderPage key="anime" title="Anime" kind="ANIME" /> },
      { path: "title/:id", element: <TitlePage /> },
      { path: "search", element: <SearchPage /> },
      { path: "libraries", element: <LibrariesPage /> },
      { path: "*", element: <Navigate to="/" replace /> },
    ],
  },
]);

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
