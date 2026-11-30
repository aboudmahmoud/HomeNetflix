import { useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { useHome, useSearch } from "../api/queries";
import { EmptyState, ErrorBox, Hero, Row, Spinner, TitleCard } from "../components/ui";
import { errorMessage } from "../api/client";

function NoLibraryYet() {
  return (
    <EmptyState title="Your library is empty">
          Add the folders where your movies, shows and anime live, and Nexus will scan them.
          <div className="mt-6">
            <Link to="/libraries?add=1" className="rounded-md bg-accent px-5 py-2.5 font-semibold text-white">
              Add media folders
            </Link>
          </div>
    </EmptyState>
  );
}

const ROW_LINKS: Record<string, string> = { movies: "/movies", shows: "/shows", anime: "/anime" };

export function HomePage() {
  const home = useHome();
  if (home.isLoading) return <Spinner />;
  if (home.error) return <div className="p-24"><ErrorBox message={errorMessage(home.error)} /></div>;
  const rows = home.data ?? [];
  if (rows.length === 0) return <div className="pt-16"><NoLibraryYet /></div>;
  const hero = rows[0]?.items[0];
  return (
    <div className="pb-16">
      {hero && <Hero item={hero} />}
      <div className="relative z-10 -mt-[8vw]">
        {rows.map((row) => (
          <Row key={row.id} title={row.title} items={row.items} to={ROW_LINKS[row.id]} />
        ))}
      </div>
    </div>
  );
}

export function SearchPage() {
  const [params] = useSearchParams();
  const q = params.get("q") ?? "";
  const [debounced, setDebounced] = useState(q);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(q), 150);
    return () => clearTimeout(t);
  }, [q]);
  const results = useSearch(debounced);

  return (
    <div className="px-4 pb-16 pt-28 md:px-12 md:pt-24">
      {!debounced.trim() ? (
        <EmptyState title="Search your library">Type a movie or show title in the search box.</EmptyState>
      ) : results.isLoading ? (
        <Spinner label="Searching" />
      ) : (results.data?.length ?? 0) === 0 ? (
        <EmptyState title={`No results for “${debounced}”`}>Try a different spelling or fewer words.</EmptyState>
      ) : (
        <>
          <h1 className="mb-6 text-xl text-muted">
            Results for <span className="font-semibold text-ink">“{debounced}”</span>
          </h1>
          <div className="grid grid-cols-2 gap-x-3 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6">
            {results.data?.map((item) => (
              <TitleCard key={item.id} item={item} />
            ))}
          </div>
        </>
      )}
    </div>
  );
}
