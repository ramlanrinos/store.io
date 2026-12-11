package io.store.catalog.category;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {

    private final CategoryRepository categories;

    public CategoryService(CategoryRepository categories) {
        this.categories = categories;
    }

    /** The category list is small and fixed, so it is the one list that is not paged. */
    @Transactional(readOnly = true)
    public List<Category> listAll() {
        return categories.findAllByOrderByIdAsc();
    }
}
