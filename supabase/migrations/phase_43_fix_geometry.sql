-- Fix for PostGIS geometry error in search_operational_customers
-- Replaces implicit or 'extensions' schema cast with 'public.geometry' to ensure it finds the type

CREATE OR REPLACE FUNCTION public.search_operational_customers(p_search_query text, p_limit integer, p_offset integer)
 RETURNS TABLE(id text, name text, address text, rbm text, tariff text, power integer, is_paid boolean, latitude double precision, longitude double precision, category text, meter_number text, is_active boolean)
 LANGUAGE plpgsql
 SECURITY DEFINER
AS $function$
BEGIN
    RETURN QUERY
    SELECT 
        c.id,
        c.name,
        c.address,
        c.rbm,
        c.tariff,
        c.power,
        c.is_paid,
        public.st_y(c.koordinat::public.geometry) as latitude,
        public.st_x(c.koordinat::public.geometry) as longitude,
        c.category,
        c.meter_number,
        c.is_active
    FROM public.customers c
    WHERE 
        (p_search_query IS NULL OR p_search_query = '' OR 
         c.id ILIKE '%' || p_search_query || '%' OR 
         c.name ILIKE '%' || p_search_query || '%' OR 
         c.meter_number ILIKE '%' || p_search_query || '%' OR 
         c.address ILIKE '%' || p_search_query || '%')
    ORDER BY c.name ASC
    LIMIT p_limit
    OFFSET p_offset;
END;
$function$;
