package com.salesanalytics.service;

import com.salesanalytics.config.CacheConfig;
import com.salesanalytics.entity.AppUser;
import com.salesanalytics.entity.Category;
import com.salesanalytics.entity.Product;
import com.salesanalytics.repository.AppUserRepository;
import com.salesanalytics.repository.CategoryRepository;
import com.salesanalytics.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.cache.CacheManager;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Seeds verified Company Seller accounts (e.g. Apex Pacific Exports LLC from USA)
 * and assigns unowned catalog products to country-matched Company Sellers so
 * customers can message, quote, and order from specific companies 1-on-1.
 */
@Component
@Order(2)
public class CompanyMarketplaceSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(CompanyMarketplaceSeeder.class);

    private final AppUserRepository userRepo;
    private final ProductRepository productRepo;
    private final CategoryRepository categoryRepo;
    private final PasswordEncoder passwordEncoder;
    private final CacheManager cacheManager;

    public CompanyMarketplaceSeeder(AppUserRepository userRepo,
                                    ProductRepository productRepo,
                                    CategoryRepository categoryRepo,
                                    PasswordEncoder passwordEncoder,
                                    CacheManager cacheManager) {
        this.userRepo = userRepo;
        this.productRepo = productRepo;
        this.categoryRepo = categoryRepo;
        this.passwordEncoder = passwordEncoder;
        this.cacheManager = cacheManager;
    }

    private record CompanySpec(String email, String name, String country, String address) {}

    private static final List<CompanySpec> COMPANIES = List.of(
            new CompanySpec("usa.apexpacific@marketplace.com", "Apex Pacific Exports LLC (USA)", "United States", "450 Embarcadero Center, San Francisco, CA, USA"),
            new CompanySpec("japan.kyoto@marketplace.com", "Kyoto Heritage Foods Co. (Japan)", "Japan", "18 Nakagyo-ku, Kyoto 604-8006, Japan"),
            new CompanySpec("italy.alba@marketplace.com", "Alba Tartufi & Olio S.r.l. (Italy)", "Italy", "Via Vittorio Emanuele 24, Alba, Italy"),
            new CompanySpec("india.deccan@marketplace.com", "Deccan Spice & Grain Exports (India)", "India", "14 APMC Market Yard, Navi Mumbai, India"),
            new CompanySpec("uae.emirates@marketplace.com", "Emirates Dates & Saffron LLC (UAE)", "United Arab Emirates", "Al Aweer Fruit & Veg Market, Dubai, UAE"),
            new CompanySpec("germany.rheinland@marketplace.com", "Rheinland Gourmet GmbH (Germany)", "Germany", "Hafenstrasse 88, Hamburg, Germany"),
            new CompanySpec("peru.andes@marketplace.com", "Andes Botanicals S.A. (Peru)", "Peru", "Av. Pardo y Aliaga 640, Lima, Peru"),
            new CompanySpec("global.guild@marketplace.com", "Global Trade Guild Ltd.", "International", "120 Bishopsgate, London, United Kingdom")
    );

    @Override
    @Transactional
    public void run(String... args) {
        try {
            // 1. Ensure all Company Seller accounts exist and are verified
            String encodedPass = passwordEncoder.encode("Seller@123");
            for (CompanySpec c : COMPANIES) {
                if (userRepo.findByEmailIgnoreCase(c.email()).isEmpty()) {
                    AppUser seller = new AppUser();
                    seller.setFullName(c.name());
                    seller.setEmail(c.email());
                    seller.setPasswordHash(encodedPass);
                    seller.setRole("USER");
                    seller.setVerified(true);
                    seller.setDefaultAddress(c.address());
                    userRepo.save(seller);
                }
            }

            // 2. Seed flagship USA Company X products if missing
            seedUsaCompanyProducts();

            // 3. Assign any unowned products (sellerEmail == null or blank) to country-matched company
            List<Product> all = productRepo.findAll();
            List<Product> updated = new ArrayList<>();
            for (Product p : all) {
                if (p.getSellerEmail() == null || p.getSellerEmail().isBlank()) {
                    CompanySpec owner = matchCompanyForCountry(p.getOriginCountry());
                    p.setSellerEmail(owner.email());
                    p.setSellerName(owner.name());
                    updated.add(p);
                }
            }
            if (!updated.isEmpty()) {
                productRepo.saveAll(updated);
                CacheConfig.evictAll(cacheManager);
                log.info("Assigned {} products to country-matched Company Sellers.", updated.size());
            }
        } catch (Exception e) {
            log.warn("CompanyMarketplaceSeeder skipped/partial: {}", e.getMessage());
        }
    }

    private void seedUsaCompanyProducts() {
        List<Category> cats = categoryRepo.findAll();
        if (cats.isEmpty()) return;

        Category fruits = findCat(cats, "Fruits", cats.get(0));
        Category spices = findCat(cats, "Spices", cats.get(0));
        Category food = findCat(cats, "Food", cats.get(0));
        Category grains = findCat(cats, "Grains", cats.get(0));

        CompanySpec usa = COMPANIES.get(0); // Apex Pacific Exports LLC (USA)

        record UsaItem(String sku, String name, String desc, Category cat, String price, String wholesale,
                       int moq, int stock, String unit, String grade, String pack, String shelf, String img) {}

        List<UsaItem> items = List.of(
                new UsaItem("USA-X-001", "California Nonpareil Extra No.1 Almonds",
                        "USDA Grade Extra No.1 raw California almonds directly from Sacramento Valley orchards.",
                        fruits, "980.00", "790.00", 10, 420, "kg",
                        "USDA Extra No.1 • 23/25 Count", "22.68kg Vacuum Carton", "18 Months",
                        "https://images.unsplash.com/photo-1508061253366-f7da158b6d46?auto=format&fit=crop&w=600&q=80"),
                new UsaItem("USA-X-002", "Vermont Pure Grade-A Dark Maple Syrup",
                        "Single-estate organic maple syrup tapped in northern Vermont, robust amber-dark flavor.",
                        food, "1450.00", "1180.00", 12, 260, "litre",
                        "USDA Grade-A Dark Robust • Organic", "5L Food-Grade Jug / Drum", "24 Months",
                        "https://images.unsplash.com/photo-1589301760014-d929f3979dbc?auto=format&fit=crop&w=600&q=80"),
                new UsaItem("USA-X-003", "Oregon Freeze-Dried Wild Blueberries",
                        "Whole Pacific Northwest wild blueberries, zero added sugar, high anthocyanin antioxidant grade.",
                        fruits, "1850.00", "1520.00", 8, 190, "kg",
                        "IQF / Freeze-Dried Grade A • <3% Moisture", "10kg Foil-Lined Master Box", "24 Months",
                        "https://images.unsplash.com/photo-1498557850523-fd3d118b962e?auto=format&fit=crop&w=600&q=80"),
                new UsaItem("USA-X-004", "Louisiana Smoked Cayenne & Creole Spice Lot",
                        "Sun-cured Louisiana cayenne peppers stone-milled for commercial foodservice and sauce makers.",
                        spices, "760.00", "610.00", 15, 340, "kg",
                        "ASTA 40,000 SHU • Steam Sterilized", "25kg Multi-Wall Kraft Bag", "18 Months",
                        "https://images.unsplash.com/photo-1596040033229-a9821ebd058d?auto=format&fit=crop&w=600&q=80"),
                new UsaItem("USA-X-005", "Minnesota Wild Black Rice (Hand-Harvested)",
                        "Authentic Great Lakes heirloom wild rice with nutty aroma and long whole-grain integrity.",
                        grains, "890.00", "720.00", 20, 500, "kg",
                        "Lake-Harvested Grade A • Wood-Parched", "25kg Woven Poly Sack", "24 Months",
                        "https://images.unsplash.com/photo-1586201375761-83865001e31c?auto=format&fit=crop&w=600&q=80")
        );

        boolean addedAny = false;
        for (UsaItem it : items) {
            if (!productRepo.existsBySku(it.sku())) {
                Product p = new Product();
                p.setSku(it.sku());
                p.setName(it.name());
                p.setDescription(it.desc());
                p.setCategory(it.cat());
                p.setPrice(new BigDecimal(it.price()));
                p.setWholesalePrice(new BigDecimal(it.wholesale()));
                p.setBulkMinQty(it.moq());
                p.setStockQuantity(it.stock());
                p.setUnit(it.unit());
                p.setOriginCountry("United States");
                p.setSellerEmail(usa.email());
                p.setSellerName(usa.name());
                p.setApprovalStatus("APPROVED");
                p.setGradeSpec(it.grade());
                p.setPackagingInfo(it.pack());
                p.setShelfLife(it.shelf());
                p.setNegotiable(true);
                p.setImageUrl(it.img());
                productRepo.save(p);
                addedAny = true;
            }
        }
        if (addedAny) {
            CacheConfig.evictAll(cacheManager);
            log.info("Seeded flagship USA products for {}", usa.name());
        }
    }

    private Category findCat(List<Category> cats, String keyword, Category fallback) {
        return cats.stream()
                .filter(c -> c.getName() != null && c.getName().toLowerCase().contains(keyword.toLowerCase()))
                .findFirst()
                .orElse(fallback);
    }

    private CompanySpec matchCompanyForCountry(String originCountry) {
        if (originCountry == null) return COMPANIES.get(7);
        String c = originCountry.trim().toLowerCase();
        if (c.contains("usa") || c.contains("united states") || c.contains("america")) return COMPANIES.get(0);
        if (c.contains("japan")) return COMPANIES.get(1);
        if (c.contains("italy")) return COMPANIES.get(2);
        if (c.contains("india")) return COMPANIES.get(3);
        if (c.contains("uae") || c.contains("emirates") || c.contains("dubai")) return COMPANIES.get(4);
        if (c.contains("germany")) return COMPANIES.get(5);
        if (c.contains("peru")) return COMPANIES.get(6);
        return COMPANIES.get(7);
    }
}
