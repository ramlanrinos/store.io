// Mirrors the Auth service's registration rules for fast feedback. Auth stays the authority.
export function validateCredentials(email: string, password: string): string | null {
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return "Enter a valid email address.";
  if (password.length < 8 || password.length > 72) return "Password must be 8 to 72 characters.";
  if (!/[A-Za-z]/.test(password) || !/\d/.test(password)) return "Password needs at least one letter and one digit.";
  return null;
}
