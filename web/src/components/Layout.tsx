import { useEffect, useState } from "react";
import { NavLink, Outlet, useNavigate } from "react-router";

const NAV = [
  { to: "/", label: "Home", end: true },
  { to: "/movies", label: "Movies" },
  { to: "/shows", label: "TV Shows" },
  { to: "/anime", label: "Anime" },
];

export function Layout() {
  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 8);
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, []);

  return (
    <div className="min-h-screen">
      <header
        className={`fixed inset-x-0 top-0 z-40 flex h-16 items-center gap-6 px-4 transition-colors duration-300 md:px-12 ${
          scrolled ? "bg-bg/95 backdrop-blur" : "bg-gradient-to-b from-black/80 to-transparent"
        }`}
      >
        <NavLink to="/" className="text-2xl font-black tracking-tight text-accent">
          NEXUS
        </NavLink>
        <nav className="hidden gap-5 text-sm md:flex">
          {NAV.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) => (isActive ? "font-semibold text-ink" : "text-ink/70 transition hover:text-ink")}
            >
              {item.label}
            </NavLink>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-4">
          <SearchBox />
          <NavLink
            to="/libraries"
            className={({ isActive }) =>
              `rounded-md border px-3 py-1.5 text-sm transition ${isActive ? "border-white/60 text-ink" : "border-white/20 text-ink/80 hover:border-white/60 hover:text-ink"}`
            }
          >
            Libraries
          </NavLink>
        </div>
      </header>
      <nav className="no-scrollbar fixed inset-x-0 top-16 z-30 flex gap-4 overflow-x-auto bg-bg/90 px-4 py-2 text-sm backdrop-blur md:hidden">
        {NAV.map((item) => (
          <NavLink key={item.to} to={item.to} end={item.end} className={({ isActive }) => (isActive ? "font-semibold" : "text-ink/70")}>
            {item.label}
          </NavLink>
        ))}
      </nav>
      <main>
        <Outlet />
      </main>
    </div>
  );
}

function SearchBox() {
  const navigate = useNavigate();
  const [value, setValue] = useState("");
  return (
    <form
      role="search"
      onSubmit={(e) => {
        e.preventDefault();
        navigate(`/search?q=${encodeURIComponent(value)}`);
      }}
    >
      <input
        value={value}
        onChange={(e) => {
          setValue(e.target.value);
          navigate(`/search?q=${encodeURIComponent(e.target.value)}`, { replace: true });
        }}
        placeholder="Search titles"
        aria-label="Search"
        className="w-36 rounded-md border border-white/20 bg-black/50 px-3 py-1.5 text-sm outline-none transition focus:w-56 focus:border-white/60 md:w-48"
      />
    </form>
  );
}

